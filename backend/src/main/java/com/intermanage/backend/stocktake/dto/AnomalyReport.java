package com.intermanage.backend.stocktake.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Gotowy raport anomalii działu, zapisywany jako JSON. Kwoty i artykuły liczy program, opisy pisze model AI.
 * {@code key} zostaje ten sam w następnym raporcie tej inwentaryzacji, więc „Sprawdzone” nie znika po ponowieniu.
 */
public record AnomalyReport(String summary, int articleCount, BigDecimal value, List<Brand> shortBrands,
        List<Brand> overBrands, List<Entry> articles, List<Entry> undescribed, List<Entry> lookAlikes,
        List<Never> neverReceived) {

    /** Marka z różnicami w jedną stronę; {@code count} z {@code total} artykułów marki. */
    public record Brand(String key, String name, BigDecimal value, int count, int total, AnomalyType type, String what,
            String check, List<Line> lines) {
    }

    /** Jeden artykuł, jego smaki albo para kodów. */
    public record Entry(String key, AnomalyType type, String what, String check, List<Line> lines) {
    }

    public record Line(String itm8, String ean, String name, BigDecimal quantity, BigDecimal value, boolean scanned) {
    }

    /** Sprzedawany, a nigdy nieprzyjęty. */
    public record Never(String key, Line line, BigDecimal sold) {
    }
}
