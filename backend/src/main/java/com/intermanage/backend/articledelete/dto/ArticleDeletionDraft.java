package com.intermanage.backend.articledelete.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Usunięcie artykułu do zatwierdzenia. {@code stock} z ostatniego raportu kartoteki; {@code link}: dokąd po usunięciu
 * idą jego kody EAN (puste = samo usunięcie); {@code warnings}: co przemawia przeciw usunięciu.
 */
public record ArticleDeletionDraft(String itm8, String ean, String name, String brand, BigDecimal stock, Link link,
        List<String> warnings) {

    /** {@code itm8}: przy artykule założonym po ostatnim raporcie ({@code newArticle}) jego EAN. */
    public record Link(String itm8, String name, String brand, boolean newArticle, List<String> codes) {
    }
}
