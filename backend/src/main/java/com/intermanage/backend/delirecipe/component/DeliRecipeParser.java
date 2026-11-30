package com.intermanage.backend.delirecipe.component;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.component.XlsxReader;
import com.intermanage.backend.common.exception.InvalidReportException;
import com.intermanage.backend.common.exception.InvalidWorkbookException;
import com.intermanage.backend.dataentry.service.DataEntryLinkService;

/**
 * Czyta arkusz "PROPORCJE ASORTYMENT" pliku E-haccp ({@code .xlsm}): w wierszu z napisem "PARAMETRY" (kolumna E)
 * stoją nazwy wyrobów, po jednym w kolumnie, pod nimi numer z arkusza i parametry (temperatura komory, temperatura
 * batonu, ilość gotowego produktu w kg, współczynnik jak w Mercalys, data z próby), a w kolumnie z napisem "SUROWIEC
 * I DODATKI" (C) nazwy składników, w kolejnej (D) jednostka albo partia, a na przecięciu ilość składnika w partii
 * wyrobu. Kolumny z liczbami bez nazwy wyrobu i wiersze bez nazwy składnika (pozostałości w arkuszu) są pomijane
 * z ostrzeżeniem.
 */
@Component
public class DeliRecipeParser {

    public static final String SHEET = "PROPORCJE ASORTYMENT";

    private static final Set<String> UNITS = Set.of("kg", "g", "szt", "l", "ml");
    private static final String INGREDIENT_HEADER = "surowiec i dodatki";

    public record Item(String name, BigDecimal quantity, String unit) {
    }

    public record Recipe(String name, Integer sourceNumber, BigDecimal batchYield, BigDecimal chamberTemperature,
            BigDecimal coreTemperature, BigDecimal mercalysFactor, Integer trialDays, List<Item> items) {
    }

    public record Result(List<Recipe> recipes, List<String> warnings) {
    }

    private final XlsxReader xlsxReader;

    public DeliRecipeParser(XlsxReader xlsxReader) {
        this.xlsxReader = xlsxReader;
    }

    public Result parse(Path file) throws IOException, InvalidReportException {
        Map<Integer, List<String>> rows = new TreeMap<>();
        try {
            String sheet = xlsxReader.sheetNames(file).stream()
                    .filter(name -> ReportText.normalize(name).equals(ReportText.normalize(SHEET)))
                    .findFirst()
                    .orElseThrow(() -> new InvalidReportException("W pliku nie ma arkusza „" + SHEET + "”"));
            xlsxReader.readSheet(file, sheet, (rowNumber, cells) -> rows.put(rowNumber, new ArrayList<>(cells)));
        } catch (InvalidWorkbookException e) {
            throw new InvalidReportException("Nie udało się odczytać pliku. Zapisz go w Excelu jako .xlsx albo .xlsm.");
        }
        return new Sheet(rows).read();
    }

    /** Stan czytania jednego arkusza; bean parsera jest współdzielony. */
    private static final class Sheet {

        private final Map<Integer, List<String>> rows;
        private final List<String> warnings = new ArrayList<>();

        private Sheet(Map<Integer, List<String>> rows) {
            this.rows = rows;
        }

        private Result read() throws InvalidReportException {
            int headerRow = -1;
            int paramColumn = -1;
            for (Map.Entry<Integer, List<String>> row : rows.entrySet()) {
                List<String> cells = row.getValue();
                for (int i = 0; i < cells.size(); i++) {
                    if ("parametry".equals(normalized(cells.get(i)))) {
                        headerRow = row.getKey();
                        paramColumn = i;
                        break;
                    }
                }
                if (headerRow >= 0) {
                    break;
                }
            }
            if (headerRow < 0) {
                throw new InvalidReportException("W arkuszu nie ma wiersza „PARAMETRY” z nazwami wyrobów");
            }

            // Wyroby: nazwy w wierszu nagłówka na prawo od "PARAMETRY".
            Map<Integer, String> products = new TreeMap<>();
            Set<String> keys = new HashSet<>();
            List<String> header = rows.get(headerRow);
            for (int i = paramColumn + 1; i < header.size(); i++) {
                String name = text(header.get(i));
                if (name == null) {
                    continue;
                }
                if (name.length() > 200) {
                    throw new InvalidReportException("Kolumna " + column(i) + ": nazwa wyrobu dłuższa niż 200 znaków");
                }
                if (!keys.add(DataEntryLinkService.code(name))) {
                    warnings.add("Wyrób „" + name + "” (kolumna " + column(i) + ") jest w arkuszu drugi raz, pominięty");
                    continue;
                }
                products.put(i, name);
            }
            if (products.isEmpty()) {
                throw new InvalidReportException("W wierszu „PARAMETRY” nie ma nazw wyrobów");
            }

            // Parametry: wiersze pod nagłówkiem z opisem w kolumnie "PARAMETRY", numer w wierszu tuż pod nim.
            Integer chamberRow = null;
            Integer coreRow = null;
            Integer yieldRow = null;
            Integer factorRow = null;
            Integer trialRow = null;
            Set<Integer> parameterRows = new HashSet<>();
            for (Map.Entry<Integer, List<String>> row : rows.entrySet()) {
                if (row.getKey() <= headerRow) {
                    continue;
                }
                String label = normalized(cell(row.getValue(), paramColumn));
                if (label == null) {
                    continue;
                }
                if (label.contains("komory")) {
                    chamberRow = row.getKey();
                } else if (label.contains("batonu")) {
                    coreRow = row.getKey();
                } else if (label.startsWith("ilosc gotowego")) {
                    yieldRow = row.getKey();
                } else if (label.startsWith("wspolczynnik")) {
                    factorRow = row.getKey();
                } else if (label.startsWith("data z proby")) {
                    trialRow = row.getKey();
                } else {
                    continue;
                }
                parameterRows.add(row.getKey());
            }
            Integer numberRow = rows.containsKey(headerRow + 1) && normalized(cell(rows.get(headerRow + 1),
                    paramColumn)) == null ? headerRow + 1 : null;

            // Składniki: kolumna z napisem "SUROWIEC I DODATKI", jednostka w kolejnej.
            int nameColumn = -1;
            for (Map.Entry<Integer, List<String>> row : rows.entrySet()) {
                List<String> cells = row.getValue();
                for (int i = 0; i < Math.min(cells.size(), paramColumn + 1); i++) {
                    if (INGREDIENT_HEADER.equals(normalized(cells.get(i)))) {
                        nameColumn = i;
                        break;
                    }
                }
                if (nameColumn >= 0) {
                    break;
                }
            }
            if (nameColumn < 0) {
                throw new InvalidReportException("W arkuszu nie ma kolumny „SUROWIEC I DODATKI” z nazwami składników");
            }

            Map<Integer, List<Item>> items = new TreeMap<>();
            Set<Integer> unnamedColumns = new TreeSet<>();
            List<Integer> unnamedRows = new ArrayList<>();
            for (Map.Entry<Integer, List<String>> row : rows.entrySet()) {
                int rowNumber = row.getKey();
                if (rowNumber <= headerRow || parameterRows.contains(rowNumber)
                        || (numberRow != null && rowNumber == numberRow)) {
                    continue;
                }
                List<String> cells = row.getValue();
                String name = text(cell(cells, nameColumn));
                if (name != null && INGREDIENT_HEADER.equals(ReportText.normalize(name))) {
                    continue;
                }
                if (name != null && name.length() > 200) {
                    throw new InvalidReportException("Wiersz " + rowNumber + ": nazwa składnika dłuższa niż 200 znaków");
                }
                String unitCell = normalized(cell(cells, nameColumn + 1));
                String unit = unitCell != null && UNITS.contains(unitCell) ? unitCell : "kg";
                boolean unnamedValues = false;
                for (int i = paramColumn + 1; i < cells.size(); i++) {
                    BigDecimal quantity = quantity(cells.get(i));
                    if (quantity == null) {
                        continue;
                    }
                    String product = products.get(i);
                    if (product == null) {
                        if (!header.isEmpty() && text(cell(header, i)) == null) {
                            unnamedColumns.add(i);
                        }
                        continue;
                    }
                    if (name == null) {
                        unnamedValues = true;
                        continue;
                    }
                    items.computeIfAbsent(i, key -> new ArrayList<>()).add(new Item(name, quantity, unit));
                }
                if (name == null && unnamedValues) {
                    unnamedRows.add(rowNumber);
                }
            }
            if (!unnamedColumns.isEmpty()) {
                warnings.add("Pominięto ilości w kolumnach bez nazwy wyrobu: " + columns(unnamedColumns));
            }
            if (!unnamedRows.isEmpty()) {
                warnings.add("Pominięto ilości w wierszach bez nazwy składnika: " + join(unnamedRows));
            }

            List<Recipe> recipes = new ArrayList<>();
            for (Map.Entry<Integer, String> product : products.entrySet()) {
                int i = product.getKey();
                recipes.add(new Recipe(product.getValue(),
                        integer(value(numberRow, i)),
                        decimal(value(yieldRow, i), 3),
                        decimal(value(chamberRow, i), 1),
                        decimal(value(coreRow, i), 1),
                        decimal(value(factorRow, i), 4),
                        integer(value(trialRow, i)),
                        List.copyOf(items.getOrDefault(i, List.of()))));
            }
            return new Result(recipes, warnings);
        }

        private String value(Integer row, int column) {
            return row == null ? null : cell(rows.get(row), column);
        }

        private static String cell(List<String> cells, int index) {
            return cells != null && index >= 0 && index < cells.size() ? cells.get(index) : null;
        }

        private static String text(String raw) {
            if (raw == null) {
                return null;
            }
            String text = raw.replaceAll("\\s+", " ").strip();
            return text.isEmpty() ? null : text;
        }

        private static String normalized(String raw) {
            String text = text(raw);
            return text == null ? null : ReportText.normalize(text);
        }

        /** Ilość składnika: liczba większa od zera, do 3 miejsc; tekst (np. spacja) i zero to brak składnika. */
        private static BigDecimal quantity(String raw) {
            BigDecimal value = number(raw);
            if (value == null || value.signum() <= 0) {
                return null;
            }
            BigDecimal rounded = value.setScale(3, RoundingMode.HALF_UP);
            return rounded.signum() > 0 ? rounded : null;
        }

        private static BigDecimal decimal(String raw, int scale) {
            BigDecimal value = number(raw);
            return value == null ? null : value.setScale(scale, RoundingMode.HALF_UP);
        }

        private static Integer integer(String raw) {
            BigDecimal value = number(raw);
            if (value == null) {
                return null;
            }
            try {
                return value.setScale(0, RoundingMode.HALF_UP).intValueExact();
            } catch (ArithmeticException e) {
                return null;
            }
        }

        private static BigDecimal number(String raw) {
            String text = text(raw);
            if (text == null) {
                return null;
            }
            try {
                return new BigDecimal(text.replace(',', '.'));
            } catch (NumberFormatException e) {
                return null;
            }
        }

        private static String columns(Set<Integer> indexes) {
            List<String> names = indexes.stream().limit(10).map(Sheet::column).toList();
            return String.join(", ", names) + (indexes.size() > 10 ? " i " + (indexes.size() - 10) + " innych" : "");
        }

        private static String join(List<Integer> numbers) {
            List<String> names = numbers.stream().limit(10).map(String::valueOf).toList();
            return String.join(", ", names) + (numbers.size() > 10 ? " i " + (numbers.size() - 10) + " innych" : "");
        }

        /** Litera kolumny Excela (0 = A, 26 = AA). */
        private static String column(int index) {
            StringBuilder name = new StringBuilder();
            for (int i = index + 1; i > 0; i = (i - 1) / 26) {
                name.insert(0, (char) ('A' + (i - 1) % 26));
            }
            return name.toString();
        }
    }
}
