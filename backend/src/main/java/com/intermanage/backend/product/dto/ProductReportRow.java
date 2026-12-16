package com.intermanage.backend.product.dto;

import java.math.BigDecimal;

/** Jeden artykuł z pliku, pola w jednostkach i dokładności kolumn tabeli {@code products}. */
public record ProductReportRow(
        String itm8,
        String ean,
        String name,
        String brand,
        String supplier,
        String nomenclature,
        BigDecimal salePrice,
        BigDecimal purchasePrice,
        BigDecimal stock,
        BigDecimal rotation,
        BigDecimal caseSize,
        Boolean active,
        Boolean priorityEan,
        Short vatCode,
        String unit,
        BigDecimal netContent,
        Integer dlv,
        Short rp,
        Short depositCode,
        String reference,
        Short tillCode,
        Short typeCode,
        String kind,
        Short saleUnitCode,
        /** Kod CN. {@code null} = raport bez kolumny CN (zapisany kod zostaje), pusty tekst = pusta komórka (czyści kod). */
        String cnCode,
        /** CENA_CAD: cena sprzedaży sztuki narzucona przez centralę (cadencier); starsze raporty jej nie mają. */
        BigDecimal cadencierPrice,
        /**
         * PLU (zwykle liczba całkowita, „12.0” z Excela jako „12”). {@code null} = raport bez kolumny PLU, wtedy
         * zapisana wartość zostaje; pusty tekst = kolumna jest, a komórka pusta (czyści PLU).
         */
        String plu) {
}
