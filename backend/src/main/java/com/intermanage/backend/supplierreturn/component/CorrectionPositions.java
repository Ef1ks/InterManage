package com.intermanage.backend.supplierreturn.component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import com.intermanage.backend.ksef.component.CorrectionRows;
import com.intermanage.backend.ksef.component.KsefInvoiceReader;

/**
 * Artykuły, które zmienia korekta z KSeF, z ilością oddaną dostawcy. Reguły jak w
 * {@link com.intermanage.backend.ksef.component.CorrectionKind}:
 * <ul>
 * <li>z wierszami „przed korektą”: suma ilości przed minus po. Artykuł bez takiego wiersza dostawca tylko powtórzył z
 * faktury, więc go tu nie ma.</li>
 * <li>bez nich pozycja to różnica: ilość na minusie to zwrot, a pozycja z ceną na minusie to sama obniżka ceny.</li>
 * </ul>
 */
public final class CorrectionPositions {

    private CorrectionPositions() {
    }

    /**
     * {@code returned}: ilość oddana (0 = zmiana samej ceny, na minusie = korekta dołożyła towar), {@code null}, gdy
     * faktura nie podaje ilości. {@code codes}: kody bez zer wiodących do porównania z EAN-em artykułu.
     */
    public record Position(String key, String name, String code, Set<String> codes, BigDecimal returned,
            BigDecimal price) {
    }

    public static List<Position> of(List<KsefInvoiceReader.LineCodes> lines) {
        boolean withBefore = lines.stream().anyMatch(KsefInvoiceReader.LineCodes::beforeCorrection);
        Map<Integer, Integer> pairs = withBefore ? CorrectionRows.pairs(lines) : Map.of();
        Set<Integer> added = withBefore ? CorrectionRows.added(lines, pairs) : Set.of();
        Set<String> changed = new LinkedHashSet<>();
        lines.stream().filter(KsefInvoiceReader.LineCodes::beforeCorrection).forEach(line -> changed.add(key(line)));
        Map<String, Sum> sums = new LinkedHashMap<>();
        for (int index = 0; index < lines.size(); index++) {
            KsefInvoiceReader.LineCodes line = lines.get(index);
            String key = key(pairs.containsKey(index) ? lines.get(pairs.get(index)) : line);
            if (withBefore && !line.beforeCorrection() && !changed.contains(key) && !added.contains(index)) {
                continue;
            }
            sums.computeIfAbsent(key, value -> new Sum()).add(line, withBefore);
        }
        return sums.entrySet().stream().map(entry -> entry.getValue().position(entry.getKey())).toList();
    }

    /** Kod do porównania z EAN-em: 6-14 cyfr bez zer wiodących, inaczej {@code null}. */
    public static String code(String value) {
        return value != null && value.strip().matches("\\d{6,14}") ? value.strip().replaceFirst("^0+", "") : null;
    }

    private static String key(KsefInvoiceReader.LineCodes line) {
        if (line.index() != null && !line.index().isBlank()) {
            return "index:" + line.index().strip();
        }
        if (line.gtin() != null && !line.gtin().isBlank()) {
            return "gtin:" + line.gtin().strip();
        }
        String name = line.name() == null ? "" : line.name().strip().replaceAll("\\s+", " ");
        return "name:" + name.toUpperCase(Locale.ROOT);
    }

    private static final class Sum {

        private final List<KsefInvoiceReader.LineCodes> lines = new ArrayList<>();
        private BigDecimal returned;

        void add(KsefInvoiceReader.LineCodes line, boolean withBefore) {
            lines.add(line);
            if (line.quantity() == null) {
                return;
            }
            BigDecimal value;
            if (withBefore) {
                value = line.beforeCorrection() ? line.quantity() : line.quantity().negate();
            } else {
                value = line.unitNet() != null && line.unitNet().signum() < 0 ? BigDecimal.ZERO
                        : line.quantity().negate();
            }
            returned = returned == null ? value : returned.add(value);
        }

        Position position(String key) {
            Set<String> codes = new LinkedHashSet<>();
            String shown = null;
            for (KsefInvoiceReader.LineCodes line : lines) {
                for (String value : new String[] {line.gtin(), line.index()}) {
                    String code = code(value);
                    if (code != null) {
                        codes.add(code);
                    }
                    shown = shown != null || value == null || value.isBlank() ? shown : value.strip();
                }
            }
            String name = lines.stream().map(KsefInvoiceReader.LineCodes::name)
                    .filter(value -> value != null && !value.isBlank()).findFirst().orElse(shown);
            // Cena po korekcie, a gdy korekta zeruje pozycję albo jej nie powtarza, cena sprzed korekty.
            BigDecimal price = lines.stream().filter(line -> !line.beforeCorrection())
                    .map(KsefInvoiceReader.LineCodes::unitNet).filter(value -> value != null && value.signum() != 0)
                    .findFirst().orElseGet(() -> lines.stream().map(KsefInvoiceReader.LineCodes::unitNet)
                            .filter(value -> value != null).findFirst().orElse(null));
            return new Position(key, name == null ? "Pozycja bez nazwy" : name.strip(), shown, codes, returned, price);
        }
    }
}
