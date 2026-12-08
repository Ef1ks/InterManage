package com.intermanage.backend.supplierreturn.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.collector.dto.CollectorListDetails;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.supplierreturn.entity.SupplierReturn;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnStatus;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Zwroty do dostawcy. */
public final class SupplierReturnDtos {

    private SupplierReturnDtos() {
    }

    public record SupplierRef(UUID id, String code, String name, String nip) {
    }

    /** Dokument z raportu dokumentów: bon dostawy (PZ) albo korekty (WZ, PK). */
    public record DocumentRef(UUID id, DocumentType type, String number, String bonNumber, LocalDateTime documentDate,
            String supplierDocumentNumber, BigDecimal purchaseValue) {
    }

    public record InvoiceRef(UUID id, String invoiceNumber, LocalDate issueDate, BigDecimal netAmount) {
    }

    public record Summary(UUID id, SupplierReturnStatus status, SupplierReturn.Source source, SupplierRef supplier,
            String note, Instant createdAt, String createdBy, Instant updatedAt, int lineCount,
            BigDecimal totalQuantity, List<DocumentRef> deliveries, List<DocumentRef> corrections,
            List<InvoiceRef> invoices) {
    }

    /** {@code automatic}: zrobione przez aplikację (np. korekta podpięta po EAN-ach). */
    public record Event(String kind, String detail, Instant createdAt, String createdBy, boolean automatic) {
    }

    /**
     * Które artykuły zwrotu są na podpiętym dokumencie (bonie albo korekcie z KSeF): {@code rows} to numery wierszy
     * {@code items.rows} od zera. Pusta lista przy korekcie z KSeF bez XML-a.
     */
    public record DocumentMatch(UUID id, List<Integer> rows) {
    }

    public record Details(Summary summary, CollectorListDetails items, List<DocumentMatch> matches, List<Event> events) {
    }

    /**
     * Kandydat do podpięcia z artykułami wspólnymi ze zwrotem: {@code common} ich liczba, {@code rows} numery wierszy
     * zwrotu od zera, {@code amounts} ilość i cena tych artykułów na dokumencie, {@code attached} już podpięty do tego
     * zwrotu.
     */
    public record DocumentCandidate(DocumentRef document, long common, List<Integer> rows, List<RowAmount> amounts,
            boolean attached) {
    }

    /** {@code common} puste: XML faktury nie jest jeszcze pobrany, więc nie wiadomo, co koryguje. */
    public record InvoiceCandidate(InvoiceRef invoice, Long common, List<Integer> rows, List<RowAmount> amounts,
            boolean attached) {
    }

    /**
     * Artykuł zwrotu (wiersz {@code row}) na dokumencie: suma ilości jego pozycji ze znakiem (bon korekty i korekta z
     * KSeF zwykle na minus; w korekcie z KSeF wiersz „przed korektą” odejmuje się od „po korekcie”) i cena zakupu
     * netto z pierwszej pozycji; puste, gdy dokument ich nie podaje.
     */
    public record RowAmount(int row, BigDecimal quantity, BigDecimal price) {
    }

    /** Artykuł zwrotu (wiersz od zera) z ilością, do pokazania przy kandydatach, co się zgadza, a czego brakuje. */
    public record CandidateLine(int row, String itm8, String ean, String name, BigDecimal quantity) {
    }

    public record Candidates(int lineCount, List<CandidateLine> lines, List<DocumentCandidate> deliveries,
            List<DocumentCandidate> corrections, List<InvoiceCandidate> invoices) {
    }

    public record FromCollectorRequest(@NotNull @Size(min = 1) List<UUID> listIds, @Size(max = 500) String note) {
    }

    public record Line(String itm8, String ean, @NotNull String name, String brand, @NotNull BigDecimal quantity) {
    }

    public record FromProtocolsRequest(@NotNull @Size(min = 1, max = 2000) List<@Valid Line> lines, UUID supplierId,
            @Size(max = 500) String note) {
    }

    public record StatusRequest(@NotNull SupplierReturnStatus status, @Size(max = 300) String comment) {
    }

    public record SupplierRequest(UUID supplierId) {
    }

    public record NoteRequest(@Size(max = 500) String note) {
    }

    public record AttachRequest(UUID id) {
    }
}
