package com.intermanage.backend.sales.component;

import java.util.List;

/**
 * Rejony nomenklatury, które raporty traktują osobno: poza raportami sprzedaży i niebędące towarem. Rozpiski po
 * nomenklaturze idą po kodach od 01 do 99 (bez grup z dawnego arkusza "kombajn").
 */
public final class RegionGroups {

    /**
     * Rejony, których nie liczą porównania i raporty sprzedaży (opakowania zwrotne, materiały promocyjne); ten sam warunek
     * w SQL to {@code SaleRepository.COUNTED}.
     */
    public static final List<String> EXCLUDED_FROM_REPORTS = List.of("90", "91");

    /** Torby i artykuły dla sklepów, artykuły kosztowe, opakowania zwrotne, materiały promocyjne: to nie jest towar. */
    private static final List<String> NOT_GOODS = List.of("60", "61", "90", "91");

    private RegionGroups() {
    }

    /** Czy artykuł z tej podrodziny należy do rejonu, którego nie ocenia się jak towaru (pusty kod to towar). */
    public static boolean isNotGoods(String subfamilyCode) {
        return subfamilyCode != null && NOT_GOODS.stream().anyMatch(subfamilyCode::startsWith);
    }
}
