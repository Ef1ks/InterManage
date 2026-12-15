package com.intermanage.backend.sales.component;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.component.XlsxReader;
import com.intermanage.backend.common.exception.InvalidReportException;
import com.intermanage.backend.common.exception.InvalidWorkbookException;
import com.intermanage.backend.product.component.ProductReportParser;
import com.intermanage.backend.sales.dto.ParsedPlacedOrders;

/**
 * Czyta raport zamówień z Mercalys: "PDV: 10023 - … Data: 15/12/2026 Godzina: 10:25:33", "Zestawienie :
 * Wejścia/Wyjścia: … Ruch: Zamówienie …", "Wybór Danych: Od … do …", kolumny jak w raporcie sprzedaży (ITM8 Prio,
 * EAN Prio, Nazwa, Marka, Data, Ilość…), suma i "Ilość linii:402". Ten sam układ mają inne ruchy (np. sprzedaż),
 * dlatego ruch musi być zamówieniem. Artykuł z kilku dni albo wierszy ma ilości zsumowane. Jeden błędny wiersz odrzuca
 * cały plik.
 */
@Component
public class PlacedOrderParser {

    private final XlsxReader xlsxReader;

    public PlacedOrderParser(XlsxReader xlsxReader) {
        this.xlsxReader = xlsxReader;
    }

    public ParsedPlacedOrders parse(Path file) throws IOException, InvalidReportException {
        ReportReader reader = new ReportReader();
        try {
            xlsxReader.readFirstSheet(file, reader::onRow);
        } catch (InvalidWorkbookException e) {
            throw new InvalidReportException("Nie udało się odczytać pliku. Wgraj raport zapisany jako .xlsx lub .xlsm.");
        }
        return reader.finish();
    }

    /** Stan czytania jednego pliku; bean parsera jest współdzielony, więc każdy import dostaje własny. */
    private static final class ReportReader {

        private static final Pattern STORE_NUMBER = Pattern.compile("PDV\\s*:\\s*(\\d{3,})", Pattern.CASE_INSENSITIVE);
        private static final Pattern GENERATED_AT = Pattern.compile(
                "Data\\s*:\\s*(\\d{2}/\\d{2}/\\d{4})\\s+Godzina\\s*:\\s*(\\d{1,2}:\\d{2}:\\d{2})", Pattern.CASE_INSENSITIVE);
        private static final Pattern PERIOD = Pattern.compile(
                "Od\\s+(\\d{2}/\\d{2}/\\d{4})\\s+do\\s+(\\d{2}/\\d{2}/\\d{4})", Pattern.CASE_INSENSITIVE);
        /** Po normalizacji: "zestawienie wejscia wyjscia … ruch zamowienie typ wyceny fifo". */
        private static final String ORDER_MOVEMENT = "ruch zamowienie";
        private static final Pattern DECLARED_LINES = Pattern.compile("^ilosc linii (\\d+)$");
        private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
        private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd/MM/yyyy H:mm:ss");
        private static final BigDecimal MAX_QUANTITY = new BigDecimal("1000000000");
        private static final int ITM8_LENGTH = 13;

        private static final String ITM8 = "itm8 prio";
        private static final String EAN = "ean prio";
        private static final String QUANTITY = "ilosc";

        private String storeNumber;
        private LocalDateTime generatedAt;
        private LocalDate periodFrom;
        private LocalDate periodTo;
        private boolean orders;
        private Map<String, Integer> columns;
        private Integer declaredLines;
        private int rows;
        private final Map<String, ParsedPlacedOrders.Line> lines = new LinkedHashMap<>();
        private final List<String> errors = new ArrayList<>();
        private int errorCount;

        private void onRow(int rowNumber, List<String> cells) {
            if (columns == null) {
                readPreamble(cells);
                return;
            }
            String first = cells.stream().filter(value -> value != null && !value.isBlank()).findFirst().orElse("");
            Matcher footer = DECLARED_LINES.matcher(ReportText.normalize(first));
            if (footer.matches()) {
                declaredLines = Integer.parseInt(footer.group(1));
                return;
            }
            String itm8 = cell(cells, ITM8);
            if (itm8 == null) {
                // Pusty wiersz albo suma raportu.
                return;
            }
            rows++;
            try {
                ParsedPlacedOrders.Line line = new ParsedPlacedOrders.Line(itm8(itm8), ean(cell(cells, EAN)),
                        quantity(cell(cells, QUANTITY)));
                lines.merge(line.itm8(), line, (one, other) -> new ParsedPlacedOrders.Line(one.itm8(),
                        one.ean() != null ? one.ean() : other.ean(), one.quantity().add(other.quantity())));
            } catch (IllegalArgumentException e) {
                errorCount++;
                if (errors.size() < ProductReportParser.MAX_REPORTED_ERRORS) {
                    errors.add("Wiersz " + rowNumber + ": " + e.getMessage());
                }
            }
        }

        private void readPreamble(List<String> cells) {
            Map<String, Integer> header = new HashMap<>();
            for (int i = 0; i < cells.size(); i++) {
                String value = cells.get(i);
                if (value == null || value.isBlank()) {
                    continue;
                }
                String normalized = ReportText.normalize(value);
                header.putIfAbsent(normalized, i);
                orders |= normalized.contains(ORDER_MOVEMENT);
                Matcher store = STORE_NUMBER.matcher(value);
                if (storeNumber == null && store.find()) {
                    storeNumber = store.group(1);
                }
                readDates(value);
            }
            if (header.containsKey(ITM8) && header.containsKey(QUANTITY)) {
                columns = header;
            }
        }

        private void readDates(String value) {
            try {
                Matcher generated = GENERATED_AT.matcher(value);
                if (generatedAt == null && generated.find()) {
                    generatedAt = LocalDateTime.parse(generated.group(1) + " " + generated.group(2), DATE_TIME);
                }
                Matcher period = PERIOD.matcher(value);
                if (periodFrom == null && period.find()) {
                    LocalDate from = LocalDate.parse(period.group(1), DATE);
                    periodTo = LocalDate.parse(period.group(2), DATE);
                    periodFrom = from;
                }
            } catch (DateTimeParseException ignored) {
                // Brak okresu zgłasza finish(), a data wygenerowania jest tylko informacyjna.
            }
        }

        private ParsedPlacedOrders finish() throws InvalidReportException {
            if (columns == null) {
                throw new InvalidReportException("W pliku nie ma wiersza z nagłówkami kolumn (ITM8 Prio, Ilość...). "
                        + "Czy to raport zamówień z Mercalys?");
            }
            if (!orders) {
                throw new InvalidReportException("To nie jest raport zamówień. Wygeneruj w Mercalys zestawienie "
                        + "Wejścia/Wyjścia z ruchem „Zamówienie”.");
            }
            if (storeNumber == null) {
                throw new InvalidReportException("W nagłówku raportu nie ma numeru sklepu (PDV)");
            }
            if (periodFrom == null) {
                throw new InvalidReportException("W nagłówku raportu nie ma zakresu dat (\"Wybór Danych: Od … do …\")");
            }
            if (errorCount > 0) {
                throw new InvalidReportException(
                        "Plik zawiera błędne wiersze (" + errorCount + "). Nic nie zostało zaimportowane.", errors,
                        errorCount);
            }
            if (declaredLines == null) {
                throw new InvalidReportException("Na końcu pliku nie ma wiersza z liczbą wierszy (\"Ilość linii: …\"). "
                        + "Plik może być niekompletny - wygeneruj go ponownie.");
            }
            // Jak w raporcie sprzedaży: liczba linii może obejmować wiersz z nazwami kolumn.
            if (declaredLines != rows && declaredLines != rows + 1) {
                throw new InvalidReportException("Raport deklaruje " + declaredLines + " linii, a w pliku jest "
                        + rows + ". Plik może być niekompletny - wygeneruj go ponownie.");
            }
            List<ParsedPlacedOrders.Line> ordered = lines.values().stream()
                    .filter(line -> line.quantity().signum() > 0).toList();
            if (ordered.isEmpty()) {
                throw new InvalidReportException("Plik nie zawiera żadnych zamówionych artykułów");
            }
            return new ParsedPlacedOrders(storeNumber, generatedAt, periodFrom, periodTo, ordered);
        }

        private String cell(List<String> cells, String column) {
            Integer index = columns.get(column);
            String value = index == null || index >= cells.size() ? null : cells.get(index);
            return value == null || value.isBlank() ? null : value.trim();
        }

        /** Zera wiodące zgubione przez Excela wracają: ITM8 ma zawsze 13 cyfr. */
        private static String itm8(String value) {
            if (!value.matches("\\d{1," + ITM8_LENGTH + "}")) {
                throw new IllegalArgumentException("ITM8 Prio \"" + value + "\" musi mieć do 13 cyfr");
            }
            return "0".repeat(ITM8_LENGTH - value.length()) + value;
        }

        private static String ean(String value) {
            if (value != null && !value.matches("\\d{1,14}")) {
                throw new IllegalArgumentException("EAN Prio \"" + value + "\" musi mieć do 14 cyfr");
            }
            return value;
        }

        private static BigDecimal quantity(String value) {
            if (value == null) {
                throw new IllegalArgumentException("brak wartości w kolumnie Ilość");
            }
            BigDecimal number;
            try {
                number = new BigDecimal(value.replace(',', '.').replace(" ", "")).setScale(3, RoundingMode.HALF_UP);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Ilość \"" + value + "\" nie jest liczbą");
            }
            if (number.abs().compareTo(MAX_QUANTITY) >= 0) {
                throw new IllegalArgumentException("Ilość \"" + value + "\" jest poza dopuszczalnym zakresem");
            }
            return number;
        }
    }
}
