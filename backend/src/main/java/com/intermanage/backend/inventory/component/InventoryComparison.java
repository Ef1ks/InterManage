package com.intermanage.backend.inventory.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.function.Predicate;

import com.intermanage.backend.inventory.dto.InventoryDtos.Filter;
import com.intermanage.backend.inventory.dto.InventoryDtos.Measure;
import com.intermanage.backend.inventory.dto.InventoryDtos.NomenclatureResult;
import com.intermanage.backend.inventory.dto.InventoryDtos.Summary;
import com.intermanage.backend.inventory.repository.InventorySnapshotRepository.Compared;
import com.intermanage.backend.sales.service.TopSalesService;

/**
 * Różnice inwentury: policzone minus stan, w jednostce Mercalys (przy wielopaku 1 to cały wielopak, a pojedyncza sztuka
 * z czteropaka 0,25). Artykuł, którego nie ma na żadnej liście, liczy się jako 0; niepoliczony ze stanem 0 nie jest tu
 * w ogóle. Kwoty w cenach zakupu netto.
 */
public final class InventoryComparison {

    /** Wartość filtra marki i dostawcy: artykuły bez marki albo bez przyjęcia PZ. */
    public static final String NONE = "-";

    private static final int REGION = 2;
    private static final int FAMILY = 4;

    private InventoryComparison() {
    }

    /**
     * {@code counted} puste: niepoliczony. {@code differenceValue} puste: bez ceny zakupu. {@code brand} bez wielkości
     * liter (puste: bez marki), {@code supplier}: kod ostatniego dostawcy (puste: bez przyjęcia).
     */
    public record Row(String code, String itm8, String ean, String name, String nomenclature, BigDecimal stock,
            BigDecimal counted, BigDecimal difference, BigDecimal differenceValue, String brand,
            String supplier) {

        BigDecimal value() {
            return differenceValue == null ? BigDecimal.ZERO : differenceValue;
        }
    }

    /** {@code suppliers}: kod ostatniego dostawcy po ITM8; puste, gdy nie są potrzebni. */
    public static List<Row> rows(List<Compared> found, Map<String, String> suppliers) {
        List<Row> rows = new ArrayList<>(found.size());
        for (Compared article : found) {
            BigDecimal counted = article.getCounted();
            BigDecimal difference = (counted == null ? BigDecimal.ZERO : counted).subtract(article.getStock());
            rows.add(new Row(article.getCode(), article.getItm8(), article.getEan(), article.getName(),
                    article.getNomenclature(), plain(article.getStock()), counted == null ? null : plain(counted),
                    plain(difference), article.getPurchasePrice() == null ? null
                            : difference.multiply(article.getPurchasePrice()).setScale(2, RoundingMode.HALF_UP),
                    TopSalesService.brandKey(article.getBrand()),
                    article.getItm8() == null ? "" : suppliers.getOrDefault(article.getItm8(), "")));
        }
        return rows;
    }

    public static List<Row> filter(List<Row> rows, Filter filter) {
        String text = filter.search().toLowerCase(Locale.ROOT);
        Predicate<Row> matches = row -> text.isEmpty() || contains(row.name(), text) || contains(row.ean(), text)
                || contains(row.itm8(), text);
        matches = matches.and(switch (filter.scope()) {
            case COUNTED -> row -> row.counted() != null;
            case UNCOUNTED -> row -> row.counted() == null;
            case ALL -> row -> true;
        });
        matches = matches.and(switch (filter.difference()) {
            case ANY -> row -> true;
            case DIFFERENT -> row -> row.difference().signum() != 0;
            case SHORT -> row -> row.difference().signum() < 0;
            case OVER -> row -> row.difference().signum() > 0;
            case EQUAL -> row -> row.difference().signum() == 0;
        });
        if (!filter.nomenclatures().isEmpty()) {
            matches = matches.and(row -> row.nomenclature() != null
                    && filter.nomenclatures().stream().anyMatch(row.nomenclature()::startsWith));
        }
        matches = matches.and(chosen(filter.brands(), Row::brand)).and(chosen(filter.suppliers(), Row::supplier));
        if (filter.minimum() != null && filter.minimum().signum() > 0) {
            matches = matches.and(row -> (filter.measure() == Measure.VALUE ? row.value() : row.difference()).abs()
                    .compareTo(filter.minimum()) >= 0);
        }
        Comparator<Row> byName = Comparator.comparing(Row::name).thenComparing(Row::code);
        Comparator<Row> order = switch (filter.sort()) {
            case VALUE -> Comparator.comparing((Row row) -> row.value().abs()).reversed()
                    .thenComparing(Comparator.comparing((Row row) -> row.difference().abs()).reversed())
                    .thenComparing(byName);
            case QUANTITY -> Comparator.comparing((Row row) -> row.difference().abs()).reversed().thenComparing(byName);
            case NAME -> byName;
        };
        return rows.stream().filter(matches).sorted(order).toList();
    }

    private static Predicate<Row> chosen(List<String> values, Function<Row, String> key) {
        return row -> values.isEmpty() || values.contains(key.apply(row).isEmpty() ? NONE : key.apply(row));
    }

    public static Summary summary(Collection<Row> rows) {
        int shortCount = 0;
        int overCount = 0;
        BigDecimal shortValue = BigDecimal.ZERO;
        BigDecimal overValue = BigDecimal.ZERO;
        for (Row row : rows) {
            if (row.difference().signum() < 0) {
                shortCount++;
                shortValue = shortValue.add(row.value());
            } else if (row.difference().signum() > 0) {
                overCount++;
                overValue = overValue.add(row.value());
            }
        }
        return new Summary(shortCount, shortValue, overCount, overValue, shortValue.add(overValue));
    }

    /**
     * Rejony z rodzinami w kolejności kodów, artykuły bez nomenklatury na końcu. Brak i nadwyżka są tylko z policzonych:
     * w trakcie liczenia niepoliczone byłyby prawie całym stanem sklepu, więc mają osobną liczbę i kwotę.
     */
    public static List<NomenclatureResult> byNomenclature(List<Row> rows, Map<String, String> names) {
        List<NomenclatureResult> results = new ArrayList<>();
        group(rows, REGION).forEach((region, articles) -> {
            List<NomenclatureResult> families = region.isEmpty() ? List.of()
                    : group(articles, FAMILY).entrySet().stream()
                            .map(family -> result(family.getKey(), family.getValue(), names, List.of())).toList();
            results.add(result(region, articles, names, families));
        });
        if (!results.isEmpty() && results.getFirst().code() == null) {
            results.add(results.removeFirst());
        }
        return results;
    }

    private static Map<String, List<Row>> group(List<Row> rows, int length) {
        Map<String, List<Row>> groups = new TreeMap<>();
        for (Row row : rows) {
            String code = row.nomenclature() == null || row.nomenclature().length() < length ? ""
                    : row.nomenclature().substring(0, length);
            groups.computeIfAbsent(code, key -> new ArrayList<>()).add(row);
        }
        return groups;
    }

    private static NomenclatureResult result(String code, List<Row> rows, Map<String, String> names,
            List<NomenclatureResult> families) {
        List<Row> counted = rows.stream().filter(row -> row.counted() != null).toList();
        Summary summary = summary(counted);
        BigDecimal uncounted = rows.stream().filter(row -> row.counted() == null).map(Row::value)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return new NomenclatureResult(code.isEmpty() ? null : code,
                code.isEmpty() ? "Bez nomenklatury" : names.getOrDefault(code, code), counted.size(),
                rows.size() - counted.size(), uncounted, summary.shortValue(), summary.overValue(),
                summary.netValue(), families);
    }

    private static boolean contains(String value, String text) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(text);
    }

    public static BigDecimal plain(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 0 ? stripped.setScale(0) : stripped;
    }
}
