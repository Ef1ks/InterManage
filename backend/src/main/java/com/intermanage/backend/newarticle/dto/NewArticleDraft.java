package com.intermanage.backend.newarticle.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Wypełniony formularz kartoteki do sprawdzenia przez osobę; czego serwer nie znalazł, jest puste. {@code notes}: skąd
 * są dane. {@code deposit}: towar ma kaucję ({@code depositCode} pusty = rodzaj trzeba wybrać). {@code byPiece}: kod PLU na sztuki, ceny za sztukę.
 * {@code checks}: te z {@code notes}, które osoba ma sprawdzić. {@code priceName}: nazwa do przeliczania ceny
 * sugerowanej po zmianie danych.
 */
public record NewArticleDraft(String ean, String name, String brand, String unit, BigDecimal netContent,
        String subfamilyCode, List<String> subfamilyProposals, BigDecimal vatPercent, BigDecimal purchasePrice,
        BigDecimal salePrice, UUID supplierId, boolean deposit, Short depositCode, boolean weighed,
        boolean byPiece, List<String> notes, List<String> checks, String priceName) {
}
