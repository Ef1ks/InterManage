package com.intermanage.backend.transfernote.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionalEventListener;

import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.chat.repository.ChatNoticeRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.notice.component.Matter;
import com.intermanage.backend.notice.component.NoticeSource;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferNotices;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferMovement.Status;
import com.intermanage.backend.transfernote.entity.TransferDispute;
import com.intermanage.backend.transfernote.entity.TransferNote;
import com.intermanage.backend.transfernote.repository.TransferNoteRepository;

/**
 * MM, przy których sklep ma coś zrobić: każda nowa do przeliczenia, przeliczona do przyjęcia, z różnicą, przyjęcie bez
 * wydania i MM z Mercalys bez wskazanego sklepu. Te same sprawy przypomina {@link TransferReminderService}.
 */
@Component
public class TransferMatters implements NoticeSource {

    /** Zmiana w aplikacji sprawdza sklep od razu, a raport z Mercalys najpóźniej po tym czasie. */
    private static final Duration EVERY = Duration.ofMinutes(10);

    private final TransferLedger ledger;
    private final TransferUnassignedService unassigned;
    private final TransferNoteRepository notes;
    private final ChatNoticeRepository notices;
    /** Kiedy sprawdzono sklep; zmiana MM usuwa wpis. */
    private final Map<UUID, Instant> checked = new ConcurrentHashMap<>();

    public TransferMatters(TransferLedger ledger, TransferUnassignedService unassigned, TransferNoteRepository notes,
            ChatNoticeRepository notices) {
        this.ledger = ledger;
        this.unassigned = unassigned;
        this.notes = notes;
        this.notices = notices;
    }

    @TransactionalEventListener(fallbackExecution = true)
    public void changed(TransferNotices.Changed event) {
        checked.remove(event.storeId());
    }

    @Override
    public boolean due(UUID storeId, Instant now) {
        Instant last = checked.get(storeId);
        if (last != null && Duration.between(last, now).abs().compareTo(EVERY) < 0) {
            return false;
        }
        checked.put(storeId, now);
        return true;
    }

    @Override
    public Set<ChatNoticeKind> kinds() {
        return Set.of(ChatNoticeKind.TRANSFER_COUNT, ChatNoticeKind.TRANSFER_RECOUNT, ChatNoticeKind.TRANSFER_ENTER,
                ChatNoticeKind.TRANSFER_DIFFERENCE, ChatNoticeKind.TRANSFER_PAIR, ChatNoticeKind.TRANSFER_STORE);
    }

    @Override
    public List<Matter> open(UUID storeId, List<ChatNotice> known, Instant now) {
        List<Matter> result = new ArrayList<>();
        ledger.toCount(storeId).forEach(movement -> result.add(toCount(storeId, movement.summary())));
        LocalDate today = LocalDate.ofInstant(now, StoreTime.ZONE);
        ledger.between(storeId, today.minusDays(TransferBoardService.OPEN_DAYS), today).stream()
                .map(TransferLedger.Movement::summary).forEach(movement -> {
                    if (TransferBoardService.toCorrect(movement, storeId)) {
                        result.add(matter(storeId, ChatNoticeKind.TRANSFER_DIFFERENCE, movement));
                    } else if (storeId.equals(movement.toStoreId()) && movement.status() == Status.RECOUNT) {
                        result.add(toCount(storeId, movement));
                    } else if (storeId.equals(movement.toStoreId()) && movement.status() == Status.COUNTED) {
                        result.add(matter(storeId, ChatNoticeKind.TRANSFER_ENTER, movement));
                    }
                });
        ledger.unpaired(storeId).stream().map(TransferLedger.Movement::summary).filter(TransferBoardService::toPair)
                .forEach(movement -> result.add(matter(storeId, ChatNoticeKind.TRANSFER_PAIR, movement)));
        unassigned.open(storeId).forEach(document -> result.add(withoutStore(storeId, document)));
        return result;
    }

    /** Przeliczenie odrzucone na komputerze: MM znów czeka, ale już nie jest nowa. */
    Matter toCount(UUID storeId, TransferMovement movement) {
        boolean again = movement.status() == Status.RECOUNT || notices.existsByStoreIdAndKindAndSubjectIdAndResolvedAtIsNotNull(storeId,
                ChatNoticeKind.TRANSFER_COUNT, subject(movement).toString());
        return matter(storeId, again ? ChatNoticeKind.TRANSFER_RECOUNT : ChatNoticeKind.TRANSFER_COUNT, movement);
    }

    static UUID subject(TransferMovement movement) {
        return movement.noteId() != null ? movement.noteId()
                : movement.documentId() != null ? movement.documentId() : movement.receiptId();
    }

    /** {@code storeId}: sklep, który ma coś zrobić; druga strona MM jest w opisie. */
    static Matter matter(UUID storeId, ChatNoticeKind kind, TransferMovement movement) {
        boolean incoming = storeId.equals(movement.toStoreId());
        long wrong = movement.lines().stream().filter(line -> line.difference().signum() != 0).count();
        String detail = switch (kind) {
            case TRANSFER_COUNT -> "pozycji " + movement.lines().size();
            case TRANSFER_RECOUNT -> movement.dispute() == null || movement.dispute().outcome() != null
                    ? "poprzednie przeliczenie zostało odrzucone na komputerze" : movement.dispute().description();
            case TRANSFER_ENTER -> movement.count() == null ? null : "przeliczenie: " + movement.count().by();
            case TRANSFER_DIFFERENCE -> movement.dispute() != null
                    && movement.dispute().outcome() == TransferDispute.Outcome.CONFIRMED
                            ? "po ponownym przeliczeniu ilości są te same, wprowadź poprawki"
                            : "przyjęto inną ilość, pozycji " + wrong;
            case TRANSFER_PAIR -> incoming ? "drugi sklep nie ma wydania"
                    : "drugi sklep przyjął towar, a Twój nie ma wydania";
            default -> null;
        };
        return new Matter(storeId, kind, subject(movement).toString(), TransferLedger.named(movement.number())
                + (incoming ? " od " + movement.fromStore() : " dla " + movement.toStore()), detail, url(movement),
                movement.since());
    }

    static Matter withoutStore(UUID storeId, Document document) {
        return new Matter(storeId, ChatNoticeKind.TRANSFER_STORE, document.getId().toString(),
                TransferLedger.named(document.getNumber()), "zrobiona w Mercalys, wskaż drugi sklep",
                ChatNoticeKind.TRANSFER_STORE.url(),
                // Raport z Mercalys przychodzi dopiero po dniu dokumentu.
                document.getDocumentDate().toLocalDate().plusDays(1).atStartOfDay(StoreTime.ZONE).toInstant());
    }

    /** Te same adresy co {@code transferPaths.movement} na stronie. */
    private static String url(TransferMovement movement) {
        return "/zakupy/mm/" + (movement.noteId() != null ? "mm/" + movement.noteId()
                : movement.documentId() != null ? "dokument/" + movement.documentId()
                        : "przyjecie/" + movement.receiptId());
    }

    @Override
    public Optional<UUID> resolvedBy(ChatNotice notice) {
        if (notice.getKind() == ChatNoticeKind.TRANSFER_PAIR || notice.getKind() == ChatNoticeKind.TRANSFER_STORE) {
            return Optional.empty();
        }
        UUID subject = UUID.fromString(notice.getSubjectId());
        boolean fromApp = notes.existsById(subject);
        TransferMovement movement;
        try {
            movement = ledger.find(notice.getStoreId(), fromApp ? subject : null, fromApp ? null : subject, null)
                    .summary();
        } catch (ApiException e) {
            return Optional.empty();
        }
        return switch (notice.getKind()) {
            case TRANSFER_COUNT, TRANSFER_RECOUNT -> Optional.ofNullable(movement.count())
                    .map(TransferMovement.Count::byId);
            case TRANSFER_ENTER -> approvedBy(movement.openReceiptId() != null ? movement.openReceiptId()
                    : movement.receipts().isEmpty() ? null : movement.receipts().getLast().id());
            case TRANSFER_DIFFERENCE -> approvedBy(movement.correctionId());
            default -> Optional.empty();
        };
    }

    private Optional<UUID> approvedBy(UUID noteId) {
        return noteId == null ? Optional.empty() : notes.findById(noteId).map(TransferNote::getApprovedById);
    }
}
