package com.intermanage.backend.transfernote.service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.transfernote.component.TransferLedger;
import com.intermanage.backend.transfernote.component.TransferReportPdf;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferMovement.LineStatus;
import com.intermanage.backend.transfernote.dto.TransferMovement.Status;
import com.intermanage.backend.transfernote.entity.TransferExplanation;
import com.intermanage.backend.transfernote.repository.TransferExplanationRepository;

/** Raport MM wydanych i przyjętych: co wyszło, co drugi sklep wprowadził, a co nie; „Wyjaśnione” przy różnicach. */
@Service
public class TransferReportService {

    private static final int MAX_DAYS = 366;
    /** Za tyle dni wstecz liczą się różnice na pulpicie. */
    private static final int ATTENTION_DAYS = 60;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");

    private final TransferLedger ledger;
    private final TransferReportPdf pdf;
    private final TransferExplanationRepository explanations;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final LiveEvents live;
    private final TransactionTemplate transaction;

    public TransferReportService(TransferLedger ledger, TransferReportPdf pdf,
            TransferExplanationRepository explanations, StoreRepository stores, AppUserRepository users,
            LiveEvents live, TransactionTemplate transaction) {
        this.ledger = ledger;
        this.pdf = pdf;
        this.explanations = explanations;
        this.stores = stores;
        this.users = users;
        this.live = live;
        this.transaction = transaction;
    }

    public List<TransferMovement> report(UUID storeId, LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw ApiException.badRequest("Koniec okresu jest przed początkiem");
        }
        if (ChronoUnit.DAYS.between(from, to) > MAX_DAYS) {
            throw ApiException.badRequest("Raport obejmuje najwyżej rok");
        }
        return transaction.execute(status -> ledger.between(storeId, from, to).stream()
                .map(TransferLedger.Movement::summary).toList());
    }

    /**
     * Raport dla telefonów sprzed kontroli ilości (przed 2026-12-29): znają tylko pięć stanów, a na każdym innym ekran
     * „Raport” zamyka aplikację. Przeliczona i do ponownego przeliczenia = w toku, wycofanej nie ma na liście.
     */
    public List<TransferMovement> reportForOldPhones(UUID storeId, LocalDate from, LocalDate to) {
        return report(storeId, from, to).stream().filter(movement -> movement.status() != Status.WITHDRAWN)
                .map(movement -> movement.status() == Status.COUNTED || movement.status() == Status.RECOUNT
                        ? movement.withStatus(Status.UNDERWAY) : movement)
                .toList();
    }

    /** MM z różnicą, której nikt nie poprawił ani nie wyjaśnił. */
    public long unresolvedCount(UUID storeId) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        return report(storeId, today.minusDays(ATTENTION_DAYS), today).stream()
                .filter(TransferMovement::unresolved).count();
    }

    /** Która strona MM: wydane przez sklep, przyjęte przez niego albo obie ({@code null}). */
    public enum Direction {
        ISSUED, RECEIVED
    }

    public record ExportFile(String fileName, byte[] content) {
    }

    public ExportFile print(UUID storeId, LocalDate from, LocalDate to, Direction direction, boolean differences) {
        List<TransferMovement> found = report(storeId, from, to).stream()
                .filter(movement -> direction == null || storeId.equals(direction == Direction.ISSUED
                        ? movement.fromStoreId() : movement.toStoreId()))
                .filter(movement -> !differences || movement.status() != Status.RECEIVED).toList();
        String period = from.equals(to) ? DAY.format(from) : DAY.format(from) + " - " + DAY.format(to);
        return new ExportFile("raport-mm-" + from + "_" + to + ".pdf", pdf.pdf(new TransferReportPdf.Print(
                "Raport MM wydanych i przyjętych", store(storeId) + " · " + period
                        + (differences ? " · tylko różnice" : ""), differences, found)));
    }

    public ExportFile print(UUID storeId, UUID noteId, UUID documentId, UUID receiptId) {
        TransferMovement movement = transaction.execute(status -> ledger.find(storeId, noteId, documentId, receiptId)
                .summary());
        return new ExportFile("mm-" + movement.number().replaceAll("[^A-Za-z0-9_-]+", "-") + ".pdf",
                pdf.pdf(new TransferReportPdf.Print("Wydano i przyjęto na MM", store(storeId), false,
                        List.of(movement))));
    }

    private String store(UUID storeId) {
        return stores.findById(storeId).map(TransferLedger::label)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
    }

    // --- „Wyjaśnione” ---

    public TransferMovement explain(UUID storeId, UUID noteId, UUID documentId, UUID receiptId, String description,
            UUID userId) {
        TransferMovement result = transaction.execute(status -> {
            TransferMovement movement = ledger.find(storeId, noteId, documentId, receiptId).summary();
            if (movement.receiptId() != null) {
                throw ApiException.conflict("Przyjęcie bez wydania zamyka tylko MM drugiego sklepu albo korekta");
            }
            if (movement.explanation() != null) {
                throw ApiException.conflict("Tę różnicę ktoś już wyjaśnił: " + movement.explanation().description());
            }
            if (movement.lines().stream().allMatch(line -> line.status() == LineStatus.RECEIVED)) {
                throw ApiException.conflict("Na tej MM wszystko się zgadza");
            }
            if (!movement.unresolved()) {
                throw ApiException.conflict("Różnicę można wyjaśnić dopiero po wprowadzeniu przyjęcia w Mercalys");
            }
            UUID note = movement.receiptId() != null ? movement.receiptId() : movement.noteId();
            explanations.saveAndFlush(new TransferExplanation(note, note == null ? movement.documentId() : null,
                    description.strip(), users.getReferenceById(userId)));
            return ledger.find(storeId, noteId, documentId, receiptId).summary();
        });
        publish(result);
        return result;
    }

    /** Cofnięcie „Wyjaśnione” (znacznik); widzi je sklep, który bierze udział w tej MM. */
    public TransferMovement unexplain(UUID storeId, UUID noteId, UUID documentId, UUID receiptId, UUID userId) {
        TransferMovement result = transaction.execute(status -> {
            TransferMovement movement = ledger.find(storeId, noteId, documentId, receiptId).summary();
            if (movement.explanation() != null) {
                explanations.findById(movement.explanation().id())
                        .ifPresent(found -> found.remove(users.getReferenceById(userId)));
                explanations.flush();
            }
            return ledger.find(storeId, noteId, documentId, receiptId).summary();
        });
        publish(result);
        return result;
    }

    private void publish(TransferMovement movement) {
        live.publish(movement.fromStoreId(), TransferNoteService.TOPIC, Map.of());
        live.publish(movement.toStoreId(), TransferNoteService.TOPIC, Map.of());
    }
}
