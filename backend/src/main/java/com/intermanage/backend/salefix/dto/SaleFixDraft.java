package com.intermanage.backend.salefix.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Naprawa karty artykułu do zatwierdzenia. {@code weighed}: na wagę, inaczej na sztuki. {@code unit}: kg, L albo szt., gdy
 * makro sprawdza jednostkę miary (pusta = jednostki nie zmienia), z {@code netContent}. {@code tillCode}: Przejście na
 * kasy do wpisania, gdy na karcie nie ma żadnego z {@code tillAllowed} (2 = podać cenę, 3 = warzywa na sztuki,
 * 4 = waga, 1 = zablokowanie artykułu: makro zmienia wtedy tylko przejście). {@code vatCode}: stawka, gdy karta ma VAT 0 ({@code vatPercent} do pokazania; puste = nieznana).
 * {@code scaleCode}: kod 24 etykiety z wagi. {@code unblock}: wolno zdjąć przejście 1 (blokadę). {@code current*}:
 * dane z ostatniego raportu kartoteki. {@code saleType}: Rodzaj sprz. do ustawienia (2 = tradycyjny na wagę,
 * 1 = samoobsługa na sztuki). {@code pluMissing}: towar z lady bez kodu 24 albo bez kodu PLU. {@code doubt}: co w kartotece przeczy temu rodzajowi sprzedaży.
 */
public record SaleFixDraft(String itm8, String ean, String name, String brand, boolean weighed, String currentUnit,
        String unit, BigDecimal netContent, Integer currentTillCode, int tillCode, List<Integer> tillAllowed,
        Integer currentVatCode, Integer vatCode, Integer vatPercent, String scaleCode, boolean unblock,
        boolean tillScale, String doubt, Integer currentSaleType, Integer saleType, Boolean pluMissing) {
}
