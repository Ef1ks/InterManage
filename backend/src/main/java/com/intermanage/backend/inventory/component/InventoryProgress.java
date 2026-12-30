package com.intermanage.backend.inventory.component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;

import com.intermanage.backend.inventory.component.InventoryComparison.Row;
import com.intermanage.backend.inventory.dto.InventoryDtos.Progress;
import com.intermanage.backend.inventory.dto.InventoryDtos.ProgressGroup;
import com.intermanage.backend.inventory.dto.InventoryDtos.ProgressPart;
import com.intermanage.backend.inventory.dto.InventoryDtos.ProgressQuantity;

/**
 * Ile artykułów ze stanem na plusie albo na minusie jest już policzonych: cały sklep, a w nim rejony, rodziny
 * i podrodziny. Artykuł ze stanem 0 nie wchodzi, także policzony. Osobno suma ilości z całego sklepu.
 */
public final class InventoryProgress {

    private static final int REGION = 2;
    private static final int SUBFAMILY = 6;

    private InventoryProgress() {
    }

    public static Progress of(List<Row> rows, Map<String, String> names) {
        List<Row> stocked = rows.stream().filter(row -> row.stock().signum() != 0).toList();
        return new Progress(part(stocked), quantity(rows), groups(stocked, REGION, names));
    }

    /** Stany na minusie zmniejszają sumę. Policzone są wszystkie ilości, także artykułów ze stanem 0. */
    private static ProgressQuantity quantity(List<Row> rows) {
        return new ProgressQuantity(
                InventoryComparison.plain(rows.stream().map(Row::counted).filter(Objects::nonNull)
                        .reduce(BigDecimal.ZERO, BigDecimal::add)),
                InventoryComparison.plain(rows.stream().map(Row::stock).reduce(BigDecimal.ZERO, BigDecimal::add)));
    }

    private static ProgressPart part(List<Row> rows) {
        return new ProgressPart((int) rows.stream().filter(row -> row.counted() != null).count(), rows.size());
    }

    /** Grupy w kolejności kodów; artykuły bez kodu tego poziomu są na końcu jako grupa bez kodu. */
    private static List<ProgressGroup> groups(List<Row> rows, int length, Map<String, String> names) {
        if (length > SUBFAMILY) {
            return List.of();
        }
        Map<String, List<Row>> byCode = new TreeMap<>();
        List<Row> without = new ArrayList<>();
        for (Row row : rows) {
            if (row.nomenclature() == null || row.nomenclature().length() < length) {
                without.add(row);
            } else {
                byCode.computeIfAbsent(row.nomenclature().substring(0, length), key -> new ArrayList<>()).add(row);
            }
        }
        List<ProgressGroup> groups = new ArrayList<>();
        byCode.forEach((code, articles) -> groups.add(new ProgressGroup(code, names.getOrDefault(code, code),
                part(articles), groups(articles, length + 2, names))));
        if (!without.isEmpty()) {
            groups.add(new ProgressGroup(null, "Bez nomenklatury", part(without), List.of()));
        }
        return groups;
    }
}
