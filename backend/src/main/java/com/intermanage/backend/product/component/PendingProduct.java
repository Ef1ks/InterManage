package com.intermanage.backend.product.component;

import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductDraft;

/**
 * Artykuł założony w Mercalys, którego nie ma jeszcze w raporcie kartoteki. Nie zna swojego ITM8, więc do raportu
 * zastępuje go EAN na 13 cyfrach: serwisy zapisują go w polu {@code itm8}, a makra sprawdzają wtedy kartę po EAN-ie
 * ({@link #isPending(String, String)}).
 */
public final class PendingProduct {

    private static final int LENGTH = 13;

    private PendingProduct() {
    }

    /** Dane szkicu jako artykuł do odczytu; tego obiektu się nie zapisuje. */
    public static Product of(ProductDraft draft) {
        return Product.pending(draft, thirteen(draft.getEan()));
    }

    /** ITM8 i EAN to ten sam kod: artykuł był bez ITM8, gdy powstało zlecenie. */
    public static boolean isPending(String itm8, String ean) {
        String code = key(itm8);
        return !code.isEmpty() && code.equals(key(ean));
    }

    public static String thirteen(String ean) {
        String code = key(ean);
        return code.length() >= LENGTH ? code : "0".repeat(LENGTH - code.length()) + code;
    }

    private static String key(String code) {
        return code == null ? "" : code.replaceAll("\\D", "").replaceFirst("^0+", "");
    }
}
