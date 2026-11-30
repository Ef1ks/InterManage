package com.intermanage.backend.deliprice.dto;

import com.intermanage.backend.deliprice.entity.PriceCalculation;

/**
 * Które kalkulacje: receptury kuchni (kalkulator cen garmażu, uprawnienie DELI_PRICES) albo receptury wędzarni
 * (kalkulacje prowadzone przez receptury rzeźni, uprawnienie BUTCHER_PRODUCTION). Te same opcje (odświeżenie cen,
 * Excel, plik cen zakupu, sklepy zaprzyjaźnione) działają w obu, każda na swoich kalkulacjach.
 */
public enum CalculationScope {
    KITCHEN("Ceny kuchni", "ceny-kuchni"),
    SMOKEHOUSE("Ceny wędzarni", "ceny-wedzarni");

    private final String sheetName;
    private final String filePrefix;

    CalculationScope(String sheetName, String filePrefix) {
        this.sheetName = sheetName;
        this.filePrefix = filePrefix;
    }

    public boolean includes(PriceCalculation calculation) {
        return (calculation.getRecipeId() != null) == (this == SMOKEHOUSE);
    }

    public String sheetName() {
        return sheetName;
    }

    public String filePrefix() {
        return filePrefix;
    }
}
