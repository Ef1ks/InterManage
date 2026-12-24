package com.intermanage.backend.assistant.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;
import java.util.stream.Collectors;

import org.springframework.web.util.UriComponentsBuilder;

import com.intermanage.backend.assistant.dto.AssistantReport;
import com.intermanage.backend.assistant.dto.AssistantReportRequest;
import com.intermanage.backend.assistant.dto.AssistantTable;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.exception.ApiException;

/** Wspólne części raportów asystenta: adres z filtrami, filtry słowami, podsumowanie i tabela dla telefonu. */
final class ReportPage {

    /** Ile najważniejszych pozycji dostaje model; resztę widać w raporcie. */
    static final int SUMMARY_ROWS = 8;
    /** Najwięcej wierszy tabeli w telefonie. */
    static final int TABLE_ROWS = 300;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d.MM.yyyy");

    private ReportPage() {
    }

    /** Kto i o co pyta; {@code names}: nomenklatura sklepu (kod, nazwa). */
    record Scope(UUID storeId, UUID userId, AssistantReportRequest request, Map<String, String> names) {

        Scope with(AssistantReportRequest changed) {
            return new Scope(storeId, userId, changed, names);
        }
    }

    /** Raport do pokazania, podsumowanie dla modelu i tabela dla telefonu, liczona dopiero, gdy ktoś ją otworzy. */
    record Opened(AssistantReport report, Map<String, Object> summary, Supplier<Table> table) {
    }

    /** {@code rowCount}: wszystkie wiersze, też te, których tabela nie zmieściła. */
    record Table(AssistantTable content, int rowCount) {
    }

    record Col<T>(String label, AssistantTable.Kind kind, Function<T, Object> value) {
    }

    static <T> Col<T> text(String label, Function<T, Object> value) {
        return new Col<>(label, AssistantTable.Kind.TEXT, value);
    }

    static <T> Col<T> quantity(String label, Function<T, Object> value) {
        return new Col<>(label, AssistantTable.Kind.QUANTITY, value);
    }

    static <T> Col<T> percent(String label, Function<T, Object> value) {
        return new Col<>(label, AssistantTable.Kind.PERCENT, value);
    }

    static <T> Col<T> money(String label, Function<T, BigDecimal> value) {
        return new Col<>(label, AssistantTable.Kind.MONEY, row -> money(value.apply(row)));
    }

    /** Cena zakupu z dalszymi miejscami po przecinku. */
    static <T> Col<T> price(String label, Function<T, Object> value) {
        return new Col<>(label, AssistantTable.Kind.PRICE, value);
    }

    static <T> Col<T> day(String label, Function<T, LocalDate> value) {
        return new Col<>(label, AssistantTable.Kind.DATE, row -> iso(value.apply(row)));
    }

    static <T> Col<T> month(String label, Function<T, LocalDate> value) {
        return new Col<>(label, AssistantTable.Kind.MONTH, row -> iso(value.apply(row)));
    }

    /** {@code itm8}: artykuł wiersza ({@code null} = wiersze to nie artykuły); {@code total} pusty = bez sumy. */
    static <T> Table table(String title, List<T> rows, Function<T, String> itm8, List<Object> total,
            List<Col<T>> columns) {
        return new Table(new AssistantTable(title,
                columns.stream().map(column -> new AssistantTable.Column(column.label(), column.kind())).toList(),
                rows.stream().limit(TABLE_ROWS).map(row -> new AssistantTable.Row(itm8 == null ? null
                        : itm8.apply(row), cells(columns, row))).toList(), total), rows.size());
    }

    private static <T> List<Object> cells(List<Col<T>> columns, T row) {
        // Komórki bywają puste, a List.of i toList() z null-em są do odczytu inaczej: zwykła lista.
        List<Object> cells = new ArrayList<>();
        columns.forEach(column -> cells.add(column.value().apply(row)));
        return cells;
    }

    /** Wiersz sumy; wartości mogą być puste. */
    static List<Object> total(Object... cells) {
        return Arrays.asList(cells);
    }

    static Opened opened(Scope scope, UriComponentsBuilder page, String title, String details,
            Map<String, Object> summary, Supplier<Table> table) {
        return new Opened(new AssistantReport(page.encode().build().toUriString(), title, details, scope.request()),
                summary, table);
    }

    static void checkPeriod(AssistantReportRequest request) {
        if (request.from() == null || request.to() == null) {
            throw ApiException.badRequest("Ten raport wymaga okresu: from i to");
        }
        ReportPeriod.check(request.from(), request.to());
    }

    static UriComponentsBuilder page(String path) {
        return UriComponentsBuilder.fromPath("/raporty/" + path);
    }

    static UriComponentsBuilder withPeriod(UriComponentsBuilder page, AssistantReportRequest request) {
        return page.queryParam("okres", "wlasny").queryParam("od", request.from()).queryParam("do", request.to());
    }

    static UriComponentsBuilder withCodes(UriComponentsBuilder page, List<String> codes) {
        codes.forEach(code -> page.queryParam("nom", code));
        return page;
    }

    static String range(AssistantReportRequest request) {
        return range(request.from(), request.to());
    }

    static String range(LocalDate from, LocalDate to) {
        return from.equals(to) ? DAY.format(from) : DAY.format(from) + " – " + DAY.format(to);
    }

    /** Filtry słowami: działy (do 3 nazw) albo cały sklep, potem reszta. {@code names} null = raport bez działów. */
    static String details(Map<String, String> names, List<String> codes, String... more) {
        List<String> parts = new ArrayList<>();
        if (!codes.isEmpty() && names != null) {
            parts.add(codes.stream().limit(3).map(names::get).collect(Collectors.joining(", "))
                    + (codes.size() > 3 ? " i " + (codes.size() - 3) + " więcej" : ""));
        } else if (names != null) {
            parts.add("Cały sklep");
        }
        for (String part : more) {
            if (part != null && !part.isBlank()) {
                parts.add(part);
            }
        }
        return String.join(" · ", parts);
    }

    /** Czy pozycja jest w pytanych działach (kod dowolnego poziomu); bez działów w pytaniu pasuje każda. */
    static boolean inCodes(String nomenclature, List<String> codes) {
        if (codes.isEmpty()) {
            return true;
        }
        String own = nomenclature == null ? "" : nomenclature.replaceAll("\\D", "");
        return codes.stream().anyMatch(own::startsWith);
    }

    /** „NAZWA - MARKA”; bez nazwy sam ITM8. */
    static String article(String itm8, String name, String brand) {
        return (name == null || name.isBlank() ? itm8 : name) + (brand == null || brand.isBlank() ? "" : " - " + brand);
    }

    /** „01_DELIKATESY” → „DELIKATESY”. */
    static String cleanName(String name) {
        return name == null ? "" : name.replaceFirst("^\\d+[_ ]+", "").strip();
    }

    /** Pozycja nomenklatury do wiersza; pusty kod to sprzedaż bez nomenklatury. */
    static String department(String code, String name) {
        if (code == null || code.isEmpty()) {
            return "Bez nomenklatury";
        }
        String clean = cleanName(name);
        return clean.isEmpty() ? code : code + " " + clean;
    }

    static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replace('ł', 'l')
                .replace('Ł', 'L').toLowerCase(Locale.ROOT).strip();
    }

    static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    static BigDecimal sum(List<BigDecimal> values) {
        return values.stream().filter(value -> value != null).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    static LocalDate date(LocalDateTime value) {
        return value == null ? null : value.toLocalDate();
    }

    private static String iso(LocalDate value) {
        return value == null ? null : value.toString();
    }

    /** Mapa pól w kolejności, bez pustych wartości. */
    static Map<String, Object> fields(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            if (keyValues[i + 1] != null) {
                map.put((String) keyValues[i], keyValues[i + 1]);
            }
        }
        return map;
    }
}
