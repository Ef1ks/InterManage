package com.intermanage.backend.transfernote.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNotices;
import com.intermanage.backend.transfernote.component.TransferNotices.Audience;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferMovement.Status;
import com.intermanage.backend.transfernote.entity.TransferReminder;
import com.intermanage.backend.transfernote.entity.TransferReminder.Stage;
import com.intermanage.backend.transfernote.repository.TransferReminderRepository;

/**
 * Przypomnienia o MM, które czekają za długo: po dobie osobom, które mają coś zrobić, a po dwóch dobach kierownikom obu
 * sklepów. Każde idzie raz, a kilka MM jednego sklepu łączy się w jedno powiadomienie. Niczego nie blokują. MM bez pary
 * (przyjęcie bez wydania, dokument bez wskazanego sklepu) przypominają się kierownikom co tydzień, aż ktoś je zamknie.
 */
@Service
public class TransferReminderService {

    static final int FIRST_HOURS = 24;
    static final int SECOND_HOURS = 48;
    /** MM starsze niż tyle dni ktoś już świadomie zostawił (albo są sprzed kontroli ilości). */
    private static final int OLDEST_DAYS = 14;

    private static final int WEEK_HOURS = 7 * 24;
    /** Tyle numerów mieści się w powiadomieniu. */
    private static final int LISTED = 3;

    private static final Logger log = LoggerFactory.getLogger(TransferReminderService.class);

    private final TransferLedger ledger;
    private final TransferUnassignedService unassigned;
    private final TransferNotices notices;
    private final TransferReminderRepository reminders;
    private final StoreRepository stores;
    private final TransactionTemplate transaction;

    public TransferReminderService(TransferLedger ledger, TransferUnassignedService unassigned,
            TransferNotices notices, TransferReminderRepository reminders, StoreRepository stores, TransactionTemplate transaction) {
        this.ledger = ledger;
        this.unassigned = unassigned;
        this.notices = notices;
        this.reminders = reminders;
        this.stores = stores;
        this.transaction = transaction;
    }

    /** MM na etapie, na którym ruch ma sklep z {@link #late}. */
    private record Late(Stage stage, TransferMovement movement) {

        private UUID subject() {
            return movement.noteId() != null ? movement.noteId() : movement.documentId();
        }
    }

    public void remind(Instant now) {
        List<UUID> ids = stores.findActiveOrdered().stream().map(Store::getId).toList();
        Map<UUID, Set<String>> managers = new HashMap<>();
        for (UUID storeId : ids) {
            try {
                transaction.executeWithoutResult(status -> {
                    remind(storeId, now, managers);
                    remindOfPairs(storeId, now, managers);
                    remindOfStores(storeId, now, managers);
                });
            } catch (RuntimeException e) {
                log.warn("Przypomnienia o MM sklepu {}", storeId, e);
            }
        }
        managers.forEach((storeId, texts) -> transaction.executeWithoutResult(status -> notices.push(storeId,
                Audience.MANAGERS, "MM czekają ponad dwie doby", String.join(". ", texts), List.of())));
    }

    private void remind(UUID storeId, Instant now, Map<UUID, Set<String>> managers) {
        Map<Stage, List<TransferMovement>> first = new EnumMap<>(Stage.class);
        for (Late late : late(storeId, now)) {
            TransferMovement movement = late.movement();
            if (once(late, FIRST_HOURS)) {
                first.computeIfAbsent(late.stage(), stage -> new ArrayList<>()).add(movement);
            }
            if (hours(movement, now) >= SECOND_HOURS && once(late, SECOND_HOURS)) {
                String text = text(late.stage(), movement);
                managers.computeIfAbsent(movement.fromStoreId(), id -> new LinkedHashSet<>()).add(text);
                managers.computeIfAbsent(movement.toStoreId(), id -> new LinkedHashSet<>()).add(text);
            }
        }
        first.forEach((stage, movements) -> notices.push(storeId, stage == Stage.COUNT ? Audience.COUNTING
                : Audience.OFFICE, title(stage), movements.stream().map(movement -> movement.number() + " ("
                        + (stage == Stage.DIFFERENCE ? movement.toStore() : movement.fromStore()) + ")")
                .collect(Collectors.joining(", ")), List.of()));
    }

    /** Przyjęcia bez wydania: po dobie obu sklepom, potem kierownikom obu. */
    private void remindOfPairs(UUID storeId, Instant now, Map<UUID, Set<String>> managers) {
        Map<UUID, List<String>> first = new HashMap<>();
        ledger.unpaired(storeId).stream().map(TransferLedger.Movement::summary)
                .filter(movement -> storeId.equals(movement.toStoreId()) && TransferBoardService.toPair(movement))
                .forEach(movement -> {
                    long hours = hours(movement.since(), now);
                    String text = movement.number() + ": " + movement.toStore() + " przyjął towar od "
                            + movement.fromStore() + ", a nie ma wydania";
                    List<UUID> both = List.of(movement.fromStoreId(), movement.toStoreId());
                    if (hours >= FIRST_HOURS && once(movement.receiptId(), Stage.PAIR, movement.since(), FIRST_HOURS)) {
                        both.forEach(id -> first.computeIfAbsent(id, key -> new ArrayList<>()).add(text));
                    }
                    if (hours >= SECOND_HOURS
                            && once(movement.receiptId(), Stage.PAIR, movement.since(), week(hours))) {
                        both.forEach(id -> managers.computeIfAbsent(id, key -> new LinkedHashSet<>()).add(text));
                    }
                });
        first.forEach((id, texts) -> notices.push(id, Audience.OFFICE, "Przyjęcie bez wydania", listed(texts, ". "),
                List.of()));
    }

    /** MM z Mercalys, przy których nikt nie wskazał sklepu. */
    private void remindOfStores(UUID storeId, Instant now, Map<UUID, Set<String>> managers) {
        List<String> first = new ArrayList<>();
        List<String> later = new ArrayList<>();
        for (Document document : unassigned.open(storeId)) {
            Instant since = document.getDocumentDate().atZone(StoreTime.ZONE).toInstant();
            long hours = hours(since, now);
            if (hours >= FIRST_HOURS && once(document.getId(), Stage.STORE, since, FIRST_HOURS)) {
                first.add(document.getNumber());
            }
            if (hours >= SECOND_HOURS && once(document.getId(), Stage.STORE, since, week(hours))) {
                later.add(document.getNumber());
            }
        }
        if (!first.isEmpty()) {
            notices.push(storeId, Audience.OFFICE, "Wskaż sklep przy MM z Mercalys", listed(first, ", "), List.of());
        }
        if (!later.isEmpty()) {
            managers.computeIfAbsent(storeId, id -> new LinkedHashSet<>()).add("MM z Mercalys bez wskazanego sklepu: "
                    + listed(later, ", "));
        }
    }

    /** Ostatnie przypomnienie, na które przyszła pora: po dwóch dobach i potem co tydzień. */
    private static int week(long hours) {
        return (int) (SECOND_HOURS + (hours - SECOND_HOURS) / WEEK_HOURS * WEEK_HOURS);
    }

    private static String listed(List<String> texts, String separator) {
        return texts.stream().limit(LISTED).collect(Collectors.joining(separator))
                + (texts.size() > LISTED ? separator + "i jeszcze " + (texts.size() - LISTED) : "");
    }

    private List<Late> late(UUID storeId, Instant now) {
        List<Late> result = new ArrayList<>();
        ledger.toCount(storeId).forEach(movement -> result.add(new Late(Stage.COUNT, movement.summary())));
        LocalDate today = LocalDate.ofInstant(now, StoreTime.ZONE);
        ledger.between(storeId, today.minusDays(TransferBoardService.OPEN_DAYS), today).stream()
                .map(TransferLedger.Movement::summary).forEach(movement -> {
                    if (TransferBoardService.toCorrect(movement, storeId)) {
                        result.add(new Late(Stage.DIFFERENCE, movement));
                    } else if (storeId.equals(movement.toStoreId()) && movement.status() == Status.RECOUNT) {
                        result.add(new Late(Stage.COUNT, movement));
                    } else if (storeId.equals(movement.toStoreId()) && movement.status() == Status.COUNTED) {
                        result.add(new Late(Stage.ENTER, movement));
                    }
                });
        return result.stream().filter(one -> one.movement().since() != null
                && hours(one.movement(), now) >= FIRST_HOURS
                && hours(one.movement(), now) < OLDEST_DAYS * 24L).toList();
    }

    private static long hours(TransferMovement movement, Instant now) {
        return hours(movement.since(), now);
    }

    private static long hours(Instant since, Instant now) {
        return Duration.between(since, now).toHours();
    }

    private boolean once(Late late, int hours) {
        return once(late.subject(), late.stage(), late.movement().since(), hours);
    }

    private boolean once(UUID subject, Stage stage, Instant since, int hours) {
        if (reminders.existsBySubjectIdAndStageAndSinceAndHours(subject, stage, since, hours)) {
            return false;
        }
        reminders.save(new TransferReminder(subject, stage, since, hours));
        return true;
    }

    private static String title(Stage stage) {
        return switch (stage) {
            case COUNT -> "MM czeka na przeliczenie";
            case ENTER -> "Przeliczona MM czeka na przyjęcie";
            case DIFFERENCE -> "Poprawki do MM czekają na wprowadzenie";
            case PAIR -> "Przyjęcie bez wydania";
            case STORE -> "Wskaż sklep przy MM z Mercalys";
        };
    }

    private static String text(Stage stage, TransferMovement movement) {
        return movement.number() + ": " + switch (stage) {
            case COUNT -> movement.toStore() + " nie przeliczył towaru";
            case ENTER -> movement.toStore() + " nie przyjął jej na komputerze";
            case DIFFERENCE -> movement.fromStore() + " nie wprowadził poprawek";
            case PAIR, STORE -> "czeka na drugi sklep";
        };
    }
}
