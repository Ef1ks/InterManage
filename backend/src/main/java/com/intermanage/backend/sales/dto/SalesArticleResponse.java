package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.intermanage.backend.cadtop.dto.CadPrices;
import com.intermanage.backend.nomenclature.dto.NomenclatureOption;

/**
 * Artykuł z kartoteki sklepu w raporcie sprzedaży: dane, ceny, stan i rotacja z ostatniego raportu kartoteki, w którym
 * był ({@code reportGeneratedAt}), oraz jego rejon, rodzina i podrodzina ({@code nomenclaturePath}, od rejonu).
 * {@code vatPercent}: z kodu stawki z kartoteki, bez niego z ostatniego dokumentu artykułu; pusty, gdy nieznany.
 * {@code cadencierPrice}: CENA_CAD z ostatniego raportu kartoteki; {@code cadencierCurrent}: dzisiejsze ceny artykułu
 * aktywnego w cadencier z pliku TOP (zakup netto, sprzedaż brutto). {@code promoPrice}, {@code promoFrom}, {@code promoTo}:
 * trwająca dziś promocja z kasy (pliki TRACEART), {@code salePrice} jest wtedy ceną regularną; poza promocją puste.
 * {@code mergedArticles}: artykuły usunięte z kartoteki, których EAN przeszedł na ten artykuł, więc ich sprzedaż
 * i dokumenty liczą się na tej karcie; {@code mergedInto}: artykuł, z którym połączono ten (gdy sam jest usunięty).
 */
public record SalesArticleResponse(
        String itm8,
        String ean,
        String name,
        String brand,
        String supplier,
        String unit,
        Boolean active,
        BigDecimal salePrice,
        BigDecimal purchasePrice,
        BigDecimal vatPercent,
        BigDecimal stock,
        BigDecimal rotation,
        BigDecimal caseSize,
        String plu,
        LocalDateTime reportGeneratedAt,
        List<NomenclatureOption> nomenclaturePath,
        boolean cadencier,
        BigDecimal cadencierPrice,
        CadPrices.Price cadencierCurrent,
        BigDecimal promoPrice,
        LocalDate promoFrom,
        LocalDate promoTo,
        List<Merged> mergedArticles,
        Merged mergedInto) {

    /** Połączony artykuł: ITM8, nazwa z kartoteki i EAN, przez który się połączył. */
    public record Merged(String itm8, String name, String ean) {
    }
}
