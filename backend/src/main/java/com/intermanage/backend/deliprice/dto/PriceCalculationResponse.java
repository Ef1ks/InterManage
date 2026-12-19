package com.intermanage.backend.deliprice.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.deliprice.entity.CalculationMode;

/**
 * Kalkulacja ze składnikami i ich zapamiętanymi cenami. {@code markupPercent} to marża od sprzedaży brutto, z którą
 * liczy się {@code salePrice}: {@code targetMarkup} ustawiona na wyrobie, a bez niej standardowa.
 */
public record PriceCalculationResponse(
        UUID id,
        FinishedProductResponse product,
        String name,
        CalculationMode mode,
        BigDecimal batchYield,
        short vatRate,
        BigDecimal markupPercent,
        BigDecimal targetMarkup,
        BigDecimal totalCost,
        BigDecimal costPerKg,
        /** Wyrób na sztuki: ile sztuk z 1 kg albo z przepisu i średnia waga sztuki w kg; puste = na wagę. */
        BigDecimal pieceCount,
        BigDecimal pieceWeight,
        /** Koszt sprzedawanej jednostki (sztuki albo 1 kg); tej samej jednostki dotyczą ceny. */
        BigDecimal unitCost,
        /** Cena do eksportu: własna, a bez niej wyliczona. */
        BigDecimal salePrice,
        BigDecimal calculatedPrice,
        BigDecimal manualPrice,
        String manualPriceSetBy,
        Instant manualPriceSetAt,
        /** Czas pracy w minutach i stawka zł/h (opcjonalne) i ich koszt, wliczony w koszt przepisu. */
        Integer laborMinutes,
        BigDecimal laborRate,
        BigDecimal laborCost,
        /** Receptura rzeźni, z której powstaje kalkulacja; taką zmienia się w recepturze. */
        UUID recipeId,
        int missingPriceCount,
        Instant pricesRefreshedAt,
        String updatedBy,
        Instant updatedAt,
        List<PriceProductResponse> items) {
}
