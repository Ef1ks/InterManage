package com.intermanage.backend.offer.dto;

import java.math.BigDecimal;
import java.util.Locale;

import com.intermanage.backend.offer.component.OfferTxtParser;
import com.intermanage.backend.offer.entity.SupplierOfferLine;

/** Pozycja pliku hurtowni do odświeżenia katalogu. */
public record OfferItem(String name, String ean, String supplierCode, BigDecimal vatRate, String unit,
        BigDecimal netPrice, BigDecimal packSize, BigDecimal salePriceGross, boolean deposit) {

    public static OfferItem of(OfferTxtParser.Line line) {
        return new OfferItem(line.name(), line.ean(), line.supplierCode(), line.vatRate(), line.unit(),
                line.netPrice(), line.packSize(), line.salePriceGross(), line.deposit());
    }

    public static OfferItem of(SupplierOfferLine line) {
        return new OfferItem(line.getName(), line.getEan(), line.getSupplierCode(), line.getVatRate(), line.getUnit(),
                line.getNetPrice(), line.getPackSize(), line.getSalePriceGross(), line.isDeposit());
    }

    /** Ten sam towar hurtowni w kolejnych plikach: EAN bez zer wiodących, bez niego numer hurtowni albo nazwa. */
    public String key() {
        String plain = ean == null ? "" : ean.replaceFirst("^0+", "");
        if (!plain.isEmpty()) {
            return plain;
        }
        return supplierCode != null && !supplierCode.isBlank() ? "nr:" + supplierCode
                : "nazwa:" + name.toLowerCase(Locale.ROOT);
    }
}
