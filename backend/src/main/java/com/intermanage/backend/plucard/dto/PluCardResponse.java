package com.intermanage.backend.plucard.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.ai.dto.AiUsageSummary;

/**
 * Karta PLU ze zdjęcia. {@code status}: {@code TO_CONFIRM} (czeka na wybór artykułu), {@code WAITING} (makro czeka na
 * komputer), {@code RUNNING}, {@code FAILED} (makro nie przeszło, można wysłać ponownie), {@code LABELS} (Karta PLU
 * zapisana, trwają etykiety i kasy), {@code DONE}, {@code LABELS_FAILED}, {@code CANCELLED}. {@code certain}: odczyt
 * na tyle pewny, że makro ruszyło bez potwierdzenia. {@code barcodes}: kody EAN z etykiety, {@code barcodeMatch}: artykuł
 * znaleziony po nich (propozycje AI tylko, gdy kod nic nie znalazł). {@code pluCode}: kod PLU artykułu odczytany przez
 * makro w Mercalys (także nowo nadany), bez odczytu z kartoteki; {@code null} = nieznany. {@code usage} tylko w odpowiedzi
 * na odczyt zdjęcia.
 */
public record PluCardResponse(UUID id, String status, String labelName, String composition, String producer,
        String storage, String productType, Integer shelfLifeDays, BigDecimal confidence, boolean certain,
        List<String> barcodes, boolean barcodeMatch,
        PluCardArticle article, String pluCode, List<PluCardArticle> candidates, MacroState macro, MacroState labels,
        String createdBy, Instant createdAt, Instant sentAt, Instant cancelledAt, AiUsageSummary usage) {

    public record PluCardArticle(UUID id, String itm8, String ean, String name, String brand) {
    }

    /** Stan makra na komputerze sklepu (status jak w zleceniach makr). */
    public record MacroState(UUID id, String status, String computer, Integer queuePosition, String waitReason,
            String message, Instant finishedAt) {
    }
}
