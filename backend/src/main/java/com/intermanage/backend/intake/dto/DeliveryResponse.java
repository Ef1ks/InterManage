package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.intake.entity.DeliveryKind;
import com.intermanage.backend.intake.entity.DeliveryPhotoKind;
import com.intermanage.backend.intake.entity.DiscrepancyResolution;

/**
 * Zgłoszona dostawa. {@code status}: NEW, CONFIRMED albo CANCELLED (anulowana, da się przywrócić).
 * {@code temperatureAlert}: temperatura poza normą ({@code DeliveryIntakeService.CHILLED_MAX} i {@code FROZEN_MAX}).
 * {@code canConfirm}: ta osoba może ją potwierdzić (inna niż zgłaszający, chyba że właściciel albo Aderon; EDIT
 * sprawdza front).
 */
public record DeliveryResponse(
        UUID id,
        DeliveryKind kind,
        String status,
        SupplierRef supplier,
        String supplierName,
        String supplierNip,
        boolean supplierRecognized,
        String documentNumber,
        LocalDate documentDate,
        String description,
        boolean quantitiesMatch,
        String discrepancyNote,
        DiscrepancyResolution discrepancyResolution,
        BigDecimal chilledTemperature,
        BigDecimal frozenTemperature,
        boolean temperatureAlert,
        List<Photo> photos,
        String createdBy,
        Instant createdAt,
        String confirmedBy,
        Instant confirmedAt,
        String cancelledBy,
        Instant cancelledAt,
        boolean canConfirm,
        Progress progress) {

    /**
     * Droga do wprowadzenia. {@code stage}: NEW (do potwierdzenia), WAITING_INVOICE, WAITING_CORRECTION,
     * ALREADY_ENTERED (faktura wprowadzona w sklepie bez automatu), READY (gotowa do wprowadzenia) albo stan
     * wprowadzania ({@code EntryState}: PREVIEW, SAVING, CLOSING, ENTERED, FAILED, MANUAL; CLOSE_QUEUED: zapisana, czeka
     * na godzinne makro zamknięć), przy anulowanej CANCELLED, DUPLICATE: zgłoszona drugi raz ({@code duplicate}).
     * {@code autoEntry}: dostawca z automatem bez akceptacji.
     * {@code xmlRegenerable}: błąd po zapisie pliku XML, „Wygeneruj XML ponownie” jest możliwe.
     * {@code invoicePickedByAi}: faktura wybrana przez AI ze zdjęcia WZ; {@code invoiceAiReason}: uzasadnienie modelu
     * (też gdy żadnej nie wybrał).
     */
    public record Progress(String stage, InvoiceRef invoice, InvoiceRef correction, boolean invoiceLinkedManually,
            boolean invoicePickedByAi, String invoiceAiReason,
            String entryError, boolean entryAuto, Integer entryEdits, Instant enteredAt,
            boolean autoEntry, boolean xmlRegenerable, Duplicate duplicate) {
    }

    /**
     * Ta sama dostawa zgłoszona wcześniej albo dalej w drodze (ten sam numer dokumentu w sklepie, etap
     * {@code DUPLICATE}): {@code invoiceNumber} jej faktury, {@code entered}: już wprowadzona.
     */
    public record Duplicate(UUID id, String createdBy, Instant createdAt, String invoiceNumber, boolean entered) {
    }

    public record InvoiceRef(UUID id, String invoiceNumber, LocalDate issueDate, BigDecimal netAmount,
            BigDecimal grossAmount) {
    }

    /** Dostawca z listy sklepu. */
    public record SupplierRef(UUID id, String code, String name, String nip) {
    }

    /** {@code path}: adres zdjęcia w API ({@code null}, gdy minęło 60 dni i pliku już nie ma). */
    public record Photo(UUID id, DeliveryPhotoKind kind, String path, Instant expiresAt) {
    }
}
