package com.intermanage.backend.basedelivery.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

import com.intermanage.backend.basedelivery.dto.BaseDeliveryLineResponse;
import com.intermanage.backend.basedelivery.dto.TemporaryNoteResponse;

/**
 * Różnice między liniami dokumentu z bazy (wszystkie nośniki) a tymczasowymi bonami z Mercalys, liczone przez serwer
 * dla „Wprowadź całą dostawę”: to samo co {@code findDifferences} we froncie ({@code differences.ts}), tylko zamiast
 * wierszy tabeli są linie dokumentu (ilość = kartony × PAK albo waga, cena C_Cesja, EAN z kartoteki). Linie i wiersze
 * o wspólnym ITM8, EAN-ie albo kodzie wagi to jeden artykuł (union-find), ilości sumowane; cena porównywana dla każdej
 * linii z ilością z najbliższą ceną artykułu w programie.
 */
public final class BaseDifferences {

    /** Ilości do 3 miejsc (kg), ceny z programu do grosza, a C_Cesja z bazy bywa dokładniejsza. */
    private static final double QUANTITY_TOLERANCE = 0.0005;
    private static final double PRICE_TOLERANCE = 0.005;
    /** „Referencja dostawcy” spoza bazy bywa krótkim kodem dostawcy (539), a nie ITM8. */
    private static final int MIN_REFERENCE_DIGITS = 5;
    private static final List<String> ORDER = List.of("missing", "extra", "quantity", "price");
    private static final Pattern SCALE_LONG = Pattern.compile("^2[1-9]\\d{10,11}$");
    private static final Pattern SCALE_SHORT = Pattern.compile("^2[1-9]\\d{4}$");

    /** Różnica jak w oknie „Wprowadź dostawę”; {@code programQuantity} pusta przy różnicy ceny. */
    public record Difference(String kind, String itm8, String ean, String name, List<String> carriers,
            double sheetQuantity, Double programQuantity, Double sheetPrice, Double programPrice) {
    }

    private BaseDifferences() {
    }

    private record Item(BaseDeliveryLineResponse line, TemporaryNoteResponse.Line note, List<String> keys) {
    }

    public static List<Difference> find(List<BaseDeliveryLineResponse> lines, List<TemporaryNoteResponse> notes) {
        List<Item> items = new ArrayList<>();
        for (BaseDeliveryLineResponse line : lines) {
            String ean = line.product() != null && line.product().catalogEan() != null ? line.product().catalogEan()
                    : line.ean();
            List<String> keys = identities(List.of(nz(line.product() == null ? null : line.product().itm8()),
                    nz(line.itm8())), List.of(nz(ean)));
            if (!keys.isEmpty()) {
                items.add(new Item(line, null, keys));
            }
        }
        for (TemporaryNoteResponse note : notes) {
            for (TemporaryNoteResponse.Line line : note.lines()) {
                String reference = digits(line.reference()).length() >= MIN_REFERENCE_DIGITS ? line.reference() : null;
                List<String> eans = new ArrayList<>();
                eans.add(nz(line.ean()));
                if (line.catalogEans() != null) {
                    line.catalogEans().forEach(code -> eans.add(nz(code)));
                }
                List<String> keys = identities(List.of(nz(line.itm8()), nz(reference)), eans);
                items.add(new Item(null, line, keys.isEmpty() ? List.of("n:" + line.name()) : keys));
            }
        }

        int[] parent = new int[items.size()];
        for (int i = 0; i < parent.length; i++) {
            parent[i] = i;
        }
        Map<String, Integer> byKey = new HashMap<>();
        for (int index = 0; index < items.size(); index++) {
            for (String key : items.get(index).keys()) {
                Integer other = byKey.putIfAbsent(key, index);
                if (other != null) {
                    parent[find(parent, index)] = find(parent, other);
                }
            }
        }
        Map<Integer, List<Item>> groups = new LinkedHashMap<>();
        for (int index = 0; index < items.size(); index++) {
            groups.computeIfAbsent(find(parent, index), root -> new ArrayList<>()).add(items.get(index));
        }

        List<Difference> result = new ArrayList<>();
        for (List<Item> group : groups.values()) {
            List<BaseDeliveryLineResponse> sheet = group.stream().map(Item::line).filter(Objects::nonNull).toList();
            List<TemporaryNoteResponse.Line> program = group.stream().map(Item::note).filter(Objects::nonNull)
                    .toList();
            double sheetQuantity = sheet.stream().mapToDouble(line -> value(line.quantity())).sum();
            double programQuantity = program.stream().mapToDouble(line -> value(line.quantity())).sum();

            if (Math.abs(sheetQuantity - programQuantity) > QUANTITY_TOLERANCE) {
                BaseDeliveryLineResponse first = sheet.isEmpty() ? null : sheet.getFirst();
                String kind = program.isEmpty() || programQuantity == 0 ? "missing"
                        : sheet.isEmpty() || sheetQuantity == 0 ? "extra" : "quantity";
                result.add(new Difference(kind,
                        first != null ? first.itm8() : program.getFirst().itm8(),
                        first != null ? ean(first) : program.getFirst().ean(),
                        first != null ? first.name() : program.getFirst().name(),
                        carriers(sheet), sheetQuantity, programQuantity,
                        average(sheet.stream().map(line -> new double[] { value(line.quantity()),
                                price(line.purchasePrice()) }).toList()),
                        average(program.stream().map(line -> new double[] { value(line.quantity()),
                                price(line.purchasePrice()) }).toList())));
            }

            List<Double> programPrices = program.stream().map(TemporaryNoteResponse.Line::purchasePrice)
                    .filter(Objects::nonNull).map(BigDecimal::doubleValue).toList();
            if (programPrices.isEmpty()) {
                continue;
            }
            for (BaseDeliveryLineResponse line : sheet) {
                if (line.purchasePrice() == null || value(line.quantity()) == 0) {
                    continue;
                }
                double price = line.purchasePrice().doubleValue();
                double closest = programPrices.stream().min(Comparator.comparingDouble(c -> Math.abs(c - price)))
                        .orElseThrow();
                if (Math.abs(closest - price) <= PRICE_TOLERANCE) {
                    continue;
                }
                result.add(new Difference("price", line.itm8(), ean(line), line.name(),
                        line.carrier() == null ? List.of() : List.of(line.carrier()), value(line.quantity()), null,
                        price, closest));
            }
        }
        result.sort(Comparator.comparingInt((Difference difference) -> ORDER.indexOf(difference.kind()))
                .thenComparing(Difference::name, Comparator.nullsLast(Comparator.naturalOrder())));
        return result;
    }

    /**
     * Łączna wartość różnic w złotych netto (zakup): ilość × cena przy brakach, nadwyżkach i ilościach, różnica ceny ×
     * ilość przy cenach. Wartości bez znaku, żeby brak jednego artykułu nie znosił się z nadwyżką innego. {@code null},
     * gdy któraś różnica ilości nie ma ceny (wartości nie da się policzyć).
     */
    public static BigDecimal value(List<Difference> differences) {
        double total = 0;
        for (Difference difference : differences) {
            if ("price".equals(difference.kind())) {
                if (difference.sheetPrice() == null || difference.programPrice() == null) {
                    return null;
                }
                total += Math.abs(difference.sheetPrice() - difference.programPrice()) * difference.sheetQuantity();
            } else {
                Double price = difference.sheetPrice() != null ? difference.sheetPrice() : difference.programPrice();
                if (price == null || Double.isNaN(price)) {
                    return null;
                }
                double program = difference.programQuantity() == null ? 0 : difference.programQuantity();
                total += Math.abs(difference.sheetQuantity() - program) * price;
            }
        }
        return BigDecimal.valueOf(total).setScale(2, RoundingMode.HALF_UP);
    }

    private static int find(int[] parent, int index) {
        int root = index;
        while (parent[root] != root) {
            root = parent[root];
        }
        while (parent[index] != root) {
            int next = parent[index];
            parent[index] = root;
            index = next;
        }
        return root;
    }

    /** ITM8 (z kartoteki, z pliku bazy, „Kod ITM8”, „Referencja dostawcy”), EAN-y i kod towaru na wagę. */
    private static List<String> identities(List<String> itm8s, List<String> eans) {
        Set<String> keys = new LinkedHashSet<>();
        itm8s.forEach(itm8 -> {
            String code = digits(itm8);
            if (!code.isEmpty()) {
                keys.add("i:" + code);
            }
        });
        eans.forEach(ean -> {
            String code = digits(ean);
            if (!code.isEmpty()) {
                keys.add("e:" + code);
            }
        });
        for (String ean : eans) {
            String scale = scaleKey(ean);
            if (scale != null) {
                keys.add(scale);
            }
        }
        return List.copyOf(keys);
    }

    /** Towar na wagę: kod z etykiety wagi i krótki EAN z kartoteki to ten sam artykuł, gdy zgadza się 6 cyfr. */
    private static String scaleKey(String ean) {
        String code = digits(ean);
        if (SCALE_LONG.matcher(code).matches()) {
            return "s:" + code.substring(0, 6);
        }
        if (SCALE_SHORT.matcher(code).matches()) {
            return "s:" + code;
        }
        return null;
    }

    /** Średnia cena ważona ilością (linie z ilością 0 tylko, gdy innych nie ma); para = ilość, cena (NaN = brak). */
    private static Double average(List<double[]> items) {
        List<double[]> priced = items.stream().filter(item -> !Double.isNaN(item[1])).toList();
        List<double[]> counted = priced.stream().filter(item -> item[0] != 0).toList();
        if (counted.isEmpty()) {
            return priced.isEmpty() ? null : priced.getFirst()[1];
        }
        double quantity = counted.stream().mapToDouble(item -> item[0]).sum();
        if (quantity == 0) {
            return counted.getFirst()[1];
        }
        return counted.stream().mapToDouble(item -> item[0] * item[1]).sum() / quantity;
    }

    private static List<String> carriers(List<BaseDeliveryLineResponse> lines) {
        return lines.stream().map(BaseDeliveryLineResponse::carrier).filter(Objects::nonNull).distinct().toList();
    }

    private static String ean(BaseDeliveryLineResponse line) {
        String ean = line.product() != null && line.product().catalogEan() != null ? line.product().catalogEan()
                : line.ean();
        return ean == null || ean.isBlank() ? null : ean;
    }

    private static double value(BigDecimal number) {
        return number == null ? 0 : number.doubleValue();
    }

    private static double price(BigDecimal number) {
        return number == null ? Double.NaN : number.doubleValue();
    }

    /** Kod do porównania: same cyfry bez zer wiodących. */
    private static String digits(String value) {
        return value == null ? "" : value.replaceAll("\\D", "").replaceFirst("^0+", "");
    }

    private static String nz(String value) {
        return value == null ? "" : value;
    }
}
