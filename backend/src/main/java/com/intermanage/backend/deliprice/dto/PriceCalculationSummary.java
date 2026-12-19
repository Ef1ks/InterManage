package com.intermanage.backend.deliprice.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

import com.intermanage.backend.deliprice.entity.CalculationMode;

/**
 * Kalkulacja na liście: wyrób, koszt 1 kg z zapamiętanych cen składników i wyliczona cena sprzedaży (marża + VAT,
 * zaokrąglona do ,99 zł). {@code missingPriceCount}: składniki bez ceny (koszt zaniżony). {@code itemCount} 0 to
 * kalkulacja bez przepisu (z automatycznego importu): czeka na składniki, a {@code salePrice} to cena z półki.
 */
public record PriceCalculationSummary(
        UUID id,
        FinishedProductResponse product,
        String name,
        CalculationMode mode,
        BigDecimal batchYield,
        short vatRate,
        BigDecimal markupPercent,
        BigDecimal targetMarkup,
        int itemCount,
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
        Instant updatedAt) {
}
