package com.intermanage.backend.transfernote.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.notice.component.Matter;
import com.intermanage.backend.notice.service.NoticeService;
import com.intermanage.backend.notice.service.NoticeService.Reminded;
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
 * sklepów, w rozmowie „Intermanage” na czacie. Każde idzie raz, a kilka MM jednego sklepu łączy się w jedną wiadomość.
 * Niczego nie blokują. MM bez pary
 * (przyjęcie bez wydania, dokument bez wskazanego sklepu) przypominają się kierownikom co tydzień, aż ktoś je zamknie.
 */
@Service
public class TransferReminderService {

    static final int FIRST_HOURS = 24;
    static final int SECOND_HOURS = 48;
    /** MM starsze niż tyle dni ktoś już świadomie zostawił (albo są sprzed kontroli ilości). */
    private static final int OLDEST_DAYS = 14;

    private static final int WEEK_HOURS = 7 * 24;

    private static final Logger log = LoggerFactory.getLogger(TransferReminderService.class);

    private final TransferLedger ledger;
    private final TransferUnassignedService unassigned;
    private final TransferMatters matters;
    private final TransferNotices audiences;
    private final NoticeService notices;
    private final TransferReminderRepository reminders;
    private final StoreRepository stores;
    private final TransactionTemplate transaction;

    public TransferReminderService(TransferLedger ledger, TransferUnassignedService unassigned, TransferMatters matters,
            TransferNotices audiences, NoticeService notices, TransferReminderRepository reminders,
            StoreRepository stores, TransactionTemplate transaction) {
        this.ledger = ledger;
        this.unassigned = unassigned;
        this.matters = matters;
        this.audiences = audiences;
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

    /** Co idzie do kierowników sklepów: jedna MM raz, choć zgłasza ją kilka stron. */
    private static final class Managers {

        private final Map<UUID, Map<Matter, Reminded>> byStore = new HashMap<>();

        private void add(UUID storeId, Matter matter, String note) {
            byStore.computeIfAbsent(storeId, id -> new LinkedHashMap<>()).put(matter, new Reminded(matter, note));
        }
    }

    public void remind(Instant now) {
        List<UUID> ids = stores.findActiveOrdered().stream().map(Store::getId).toList();
        Managers managers = new Managers();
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
        managers.byStore.forEach((storeId, list) -> transaction.executeWithoutResult(status -> tell(storeId,
                Audience.MANAGERS, "MM czekają ponad dwie doby", List.copyOf(list.values()))));
    }

    private void tell(UUID storeId, Audience audience, String headline, List<Reminded> list) {
        notices.remind(storeId, audiences.recipients(storeId, audience), headline, list);
    }

    private void remind(UUID storeId, Instant now, Managers managers) {
        Map<Stage, List<Reminded>> first = new EnumMap<>(Stage.class);
        for (Late late : late(storeId, now)) {
            TransferMovement movement = late.movement();
            Matter matter = late.stage() == Stage.COUNT ? matters.toCount(storeId, movement)
                    : TransferMatters.matter(storeId, late.stage() == Stage.ENTER ? ChatNoticeKind.TRANSFER_ENTER
                            : ChatNoticeKind.TRANSFER_DIFFERENCE, movement);
            if (once(late, FIRST_HOURS)) {
                first.computeIfAbsent(late.stage(), stage -> new ArrayList<>()).add(new Reminded(matter, null));
            }
            if (hours(movement, now) >= SECOND_HOURS && once(late, SECOND_HOURS)) {
                String text = text(late.stage(), movement);
                managers.add(movement.fromStoreId(), matter, text);
                managers.add(movement.toStoreId(), matter, text);
            }
        }
        first.forEach((stage, list) -> tell(storeId, stage == Stage.COUNT ? Audience.COUNTING : Audience.OFFICE,
                title(stage), list));
    }

    /** Przyjęcia bez wydania: po dobie obu sklepom, potem kierownikom obu. */
    private void remindOfPairs(UUID storeId, Instant now, Managers managers) {
        Map<UUID, List<Reminded>> first = new HashMap<>();
        ledger.unpaired(storeId).stream().map(TransferLedger.Movement::summary)
                .filter(movement -> storeId.equals(movement.toStoreId()) && TransferBoardService.toPair(movement))
                .forEach(movement -> {
                    long hours = hours(movement.since(), now);
                    String text = movement.toStore() + " przyjął towar od " + movement.fromStore()
                            + ", a nie ma wydania";
                    boolean day = hours >= FIRST_HOURS
                            && once(movement.receiptId(), Stage.PAIR, movement.since(), FIRST_HOURS);
                    boolean later = hours >= SECOND_HOURS
                            && once(movement.receiptId(), Stage.PAIR, movement.since(), week(hours));
                    for (UUID id : List.of(movement.fromStoreId(), movement.toStoreId())) {
                        Matter matter = TransferMatters.matter(id, ChatNoticeKind.TRANSFER_PAIR, movement);
                        if (day) {
                            first.computeIfAbsent(id, key -> new ArrayList<>()).add(new Reminded(matter, text));
                        }
                        if (later) {
                            managers.add(id, matter, text);
                        }
                    }
                });
        first.forEach((id, list) -> tell(id, Audience.OFFICE, title(Stage.PAIR), list));
    }

    /** MM z Mercalys, przy których nikt nie wskazał sklepu. */
    private void remindOfStores(UUID storeId, Instant now, Managers managers) {
        List<Reminded> first = new ArrayList<>();
        for (Document document : unassigned.open(storeId)) {
            Instant since = document.getDocumentDate().atZone(StoreTime.ZONE).toInstant();
            long hours = hours(since, now);
            Matter matter = TransferMatters.withoutStore(storeId, document);
            if (hours >= FIRST_HOURS && once(document.getId(), Stage.STORE, since, FIRST_HOURS)) {
                first.add(new Reminded(matter, null));
            }
            if (hours >= SECOND_HOURS && once(document.getId(), Stage.STORE, since, week(hours))) {
                managers.add(storeId, matter, "z Mercalys, bez wskazanego sklepu");
            }
        }
        if (!first.isEmpty()) {
            tell(storeId, Audience.OFFICE, title(Stage.STORE), first);
        }
    }

    /** Ostatnie przypomnienie, na które przyszła pora: po dwóch dobach i potem co tydzień. */
    private static int week(long hours) {
        return (int) (SECOND_HOURS + (hours - SECOND_HOURS) / WEEK_HOURS * WEEK_HOURS);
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
        return switch (stage) {
            case COUNT -> movement.toStore() + " nie przeliczył towaru";
            case ENTER -> movement.toStore() + " nie przyjął jej na komputerze";
            case DIFFERENCE -> movement.fromStore() + " nie wprowadził poprawek";
            case PAIR, STORE -> "czeka na drugi sklep";
        };
    }
}
