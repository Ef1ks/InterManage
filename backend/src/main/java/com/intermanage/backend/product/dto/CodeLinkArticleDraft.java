package com.intermanage.backend.product.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Formularz założenia artykułu, którego karta w Mercalys była pusta: dane z naszej kartoteki (ostatnie ceny mogą być
 * stare), dostawca pliku CADBEZP i inne artykuły tej marki z cenami jako podpowiedź.
 */
public record CodeLinkArticleDraft(String itm8, String ean, String name, String brand, BigDecimal vatPercent,
        BigDecimal lastPurchasePrice, BigDecimal lastSalePrice, String supplierCode, String supplierName,
        List<Sibling> siblings) {

    /** Inna odmiana tej marki z raportu kartoteki. */
    public record Sibling(String itm8, String name, BigDecimal purchasePrice, BigDecimal salePrice) {
    }
}
