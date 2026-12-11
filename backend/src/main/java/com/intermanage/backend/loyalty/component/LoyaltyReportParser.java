package com.intermanage.backend.loyalty.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.component.XlsReader;
import com.intermanage.backend.common.exception.InvalidReportException;
import com.intermanage.backend.common.exception.InvalidWorkbookException;
import com.intermanage.backend.loyalty.dto.ParsedLoyaltyReport;
import com.intermanage.backend.loyalty.dto.ParsedLoyaltyReport.Kind;
import com.intermanage.backend.loyalty.dto.ParsedLoyaltyReport.Line;

/**
 * Czyta raport wierności z portalu ({@code 10023_260101_261207_W_Wiernosc.xls}, stary .xls, arkusz „Raport”):
 * <ul>
 * <li>„Nr Sklepu: 10023 Zielona Gora (…)”, „Format wierności:” z wartością dalej w wierszu,</li>
 * <li>„od” / „do” z datą (numer dnia Excela) w kolejnej komórce,</li>
 * <li>wiersz nagłówka zaczynający się od „Rejon”: kolumny po początku nazwy (obrót z bazą, z dostawcami DDD,
 * „Obrót wg FIFO' do 2026-11-30”, „Proszę uzupełnić … od 2026-12-01 do 2026-12-07”, wskaźnik, mnożnik),</li>
 * <li>rejony „  01_Delikatesy” i sumy „Departament Suche”; mnożnik stoi przy pierwszym rejonie departamentu (komórka
 * scalona), więc dostaje go cała grupa aż do wiersza departamentu, który ją zamyka,</li>
 * <li>„Udział promocji:” należy do departamentu zamykającego grupę, „Mnożnik TOTAL” do całego raportu.</li>
 * </ul>
 */
@Component
public class LoyaltyReportParser {

    private static final Pattern STORE = Pattern.compile("(?i)nr\\s+sklepu\\s*:\\s*(\\d+)");
    private static final Pattern REGION = Pattern.compile("^\\s*([0-9][0-9,\\-]*)_(.+)$");
    private static final Pattern DATE = Pattern.compile("(\\d{4}-\\d{2}-\\d{2})");
    private static final LocalDate EXCEL_EPOCH = LocalDate.of(1899, 12, 30);

    private final XlsReader xlsReader;

    public LoyaltyReportParser(XlsReader xlsReader) {
        this.xlsReader = xlsReader;
    }

    public ParsedLoyaltyReport parse(byte[] file) throws InvalidReportException {
        List<List<String>> rows;
        try {
            rows = xlsReader.readFirstSheet(file);
        } catch (InvalidWorkbookException e) {
            throw new InvalidReportException("Nie udało się odczytać raportu wierności (plik .xls z portalu).");
        }
        String storeNumber = null;
        String format = null;
        LocalDate from = null;
        LocalDate to = null;
        LocalDate fifoUntil = null;
        LocalDate fillFrom = null;
        LocalDate fillTo = null;
        BigDecimal totalMultiplier = null;
        int label = -1;
        int base = -1;
        int ddd = -1;
        int fifo = -1;
        int fill = -1;
        int index = -1;
        int multiplier = -1;
        List<Line> lines = new ArrayList<>();
        List<Line> group = new ArrayList<>();
        BigDecimal groupMultiplier = null;
        BigDecimal promoShare = null;

        for (List<String> row : rows) {
            int first = firstFilled(row);
            if (first < 0) {
                continue;
            }
            String text = row.get(first).strip();
            String key = ReportText.normalize(text);
            if (base < 0) {
                Matcher store = STORE.matcher(text);
                if (store.find()) {
                    storeNumber = store.group(1);
                }
                for (int i = first; i < row.size(); i++) {
                    String cell = row.get(i);
                    if (cell != null && ReportText.normalize(cell).startsWith("format wiernosci")) {
                        format = nextFilled(row, i);
                    }
                }
                if (key.equals("od")) {
                    from = excelDate(nextFilled(row, first));
                } else if (key.equals("do")) {
                    to = excelDate(nextFilled(row, first));
                } else if (key.equals("rejon")) {
                    label = first;
                    for (int i = first + 1; i < row.size(); i++) {
                        String cell = row.get(i);
                        if (cell == null) {
                            continue;
                        }
                        String header = ReportText.normalize(cell);
                        if (header.startsWith("obrot z baza")) {
                            base = i;
                        } else if (header.contains("dostawcami ddd")) {
                            ddd = i;
                        } else if (header.startsWith("obrot wg fifo")) {
                            fifo = i;
                            fifoUntil = lastDate(cell);
                        } else if (header.startsWith("prosze uzupelnic")) {
                            fill = i;
                            List<LocalDate> dates = dates(cell);
                            fillFrom = dates.isEmpty() ? null : dates.getFirst();
                            fillTo = dates.size() < 2 ? null : dates.get(1);
                        } else if (header.startsWith("wskaznik")) {
                            index = i;
                        } else if (header.contains("mnoznik")) {
                            multiplier = i;
                        }
                    }
                    if (base < 0) {
                        throw new InvalidReportException("W nagłówku raportu wierności brakuje kolumny „Obrót z bazą”.");
                    }
                }
                continue;
            }
            if (first != label) {
                continue;
            }
            if (key.startsWith("udzial promocji")) {
                promoShare = number(nextFilled(row, first));
                continue;
            }
            if (key.startsWith("mnoznik total")) {
                totalMultiplier = number(nextFilled(row, first));
                continue;
            }
            Matcher region = REGION.matcher(text);
            boolean department = key.startsWith("departament");
            if (!department && !region.matches()) {
                continue;
            }
            BigDecimal rowMultiplier = number(cell(row, multiplier));
            if (!department) {
                if (groupMultiplier == null) {
                    groupMultiplier = rowMultiplier;
                }
                group.add(new Line(Kind.REGION, region.group(1), region.group(2).strip(), null,
                        money(cell(row, base)), money(cell(row, ddd)), money(cell(row, fifo)), money(cell(row, fill)),
                        number(cell(row, index)), rowMultiplier, null));
                continue;
            }
            BigDecimal applied = groupMultiplier != null ? groupMultiplier : rowMultiplier;
            for (Line line : group) {
                lines.add(new Line(line.kind(), line.code(), line.name(), text, line.basePurchase(),
                        line.dddPurchase(), line.fifoSales(), line.fillSales(), line.loyaltyIndex(),
                        line.multiplier() != null ? line.multiplier() : applied, null));
            }
            lines.add(new Line(Kind.DEPARTMENT, null, text, text, money(cell(row, base)), money(cell(row, ddd)),
                    money(cell(row, fifo)), money(cell(row, fill)), number(cell(row, index)), applied, promoShare));
            group.clear();
            groupMultiplier = null;
            promoShare = null;
        }
        // Rejony bez wiersza departamentu na końcu (nie powinno się zdarzyć) też zostają.
        lines.addAll(group);
        if (base < 0) {
            throw new InvalidReportException("W pliku nie ma wiersza nagłówka „Rejon”. Czy to raport wierności?");
        }
        if (from == null || to == null) {
            throw new InvalidReportException("W raporcie wierności brakuje okresu (od / do).");
        }
        if (lines.isEmpty()) {
            throw new InvalidReportException("Raport wierności nie ma żadnego rejonu.");
        }
        return new ParsedLoyaltyReport(storeNumber, from, to, format, fifoUntil, fillFrom, fillTo, totalMultiplier,
                List.copyOf(lines));
    }

    private static int firstFilled(List<String> row) {
        for (int i = 0; i < row.size(); i++) {
            if (row.get(i) != null && !row.get(i).isBlank()) {
                return i;
            }
        }
        return -1;
    }

    private static String nextFilled(List<String> row, int after) {
        for (int i = after + 1; i < row.size(); i++) {
            if (row.get(i) != null && !row.get(i).isBlank()) {
                return row.get(i).strip();
            }
        }
        return null;
    }

    private static String cell(List<String> row, int index) {
        if (index < 0 || index >= row.size()) {
            return null;
        }
        String value = row.get(index);
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static LocalDate excelDate(String value) {
        if (value == null) {
            return null;
        }
        try {
            return EXCEL_EPOCH.plusDays(new BigDecimal(value).longValue());
        } catch (NumberFormatException e) {
            List<LocalDate> dates = dates(value);
            return dates.isEmpty() ? null : dates.getFirst();
        }
    }

    private static List<LocalDate> dates(String text) {
        List<LocalDate> dates = new ArrayList<>();
        Matcher matcher = DATE.matcher(text);
        while (matcher.find()) {
            dates.add(LocalDate.parse(matcher.group(1)));
        }
        return dates;
    }

    private static LocalDate lastDate(String text) {
        List<LocalDate> dates = dates(text);
        return dates.isEmpty() ? null : dates.getLast();
    }

    private static BigDecimal number(String value) {
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(value.replace(',', '.').replace(" ", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal money(String value) {
        BigDecimal number = number(value);
        return number == null ? null : number.setScale(2, RoundingMode.HALF_UP);
    }
}
