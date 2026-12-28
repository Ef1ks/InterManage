package com.intermanage.backend.market.component;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.exception.InvalidReportException;

/**
 * Czyta „Raport zmian cen na kasie” (517) z programu kasowego Market, zapisany do CSV: Windows-1250, średniki, kilka
 * linii wstępu, nagłówek „Nr. kasjera;Kasjer;PLU;…” i 13 pól w wierszu. Powtórzone wiersze to kolejne sztuki z paragonu,
 * więc zostają wszystkie. Średnik w nazwie produktu nie psuje wiersza, bo pola liczymy z obu stron nazwy.
 */
@Component
public class PriceChangesParser {

    public record Row(String cashierNumber, String cashierName, String ean, String name, String receipt, String till,
            LocalDateTime soldAt, BigDecimal quantity, BigDecimal before, BigDecimal after, BigDecimal value,
            String method) {
    }

    public record Report(LocalDate from, LocalDate to, List<Row> rows) {
    }

    private static final Charset CHARSET = Charset.forName("windows-1250");
    private static final int FIELDS = 13;
    /** Pola za nazwą produktu. */
    private static final int AFTER_NAME = 9;
    private static final Pattern PERIOD = Pattern.compile("(\\d{2}\\.\\d{2}\\.\\d{4})\\s*-\\s*(\\d{2}\\.\\d{2}\\.\\d{4})");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final DateTimeFormatter DATE_TIME = DateTimeFormatter.ofPattern("dd.MM.yyyy, HH:mm");

    public Report parse(byte[] content) throws InvalidReportException {
        String[] lines = new String(content, CHARSET).split("\\r?\\n");
        LocalDate from = null;
        LocalDate to = null;
        List<Row> rows = null;
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (line.isBlank()) {
                continue;
            }
            if (rows != null) {
                rows.add(row(line, i + 1));
            } else if (ReportText.normalize(line).startsWith("nr kasjera kasjer plu nazwa produktu")) {
                rows = new ArrayList<>();
            } else {
                Matcher period = PERIOD.matcher(line);
                if (from == null && period.find()) {
                    from = LocalDate.parse(period.group(1), DATE);
                    to = LocalDate.parse(period.group(2), DATE);
                }
            }
        }
        if (from == null || rows == null) {
            throw new InvalidReportException("To nie jest raport zmian cen na kasie z Marketu.");
        }
        return new Report(from, to, rows);
    }

    private static Row row(String line, int number) throws InvalidReportException {
        String[] fields = line.split(";", -1);
        int name = fields.length - AFTER_NAME;
        if (fields.length < FIELDS) {
            throw new InvalidReportException("Raport zmian cen: linia " + number + " ma za mało pól.");
        }
        try {
            return new Row(fields[0].strip(), fields[1].strip(), fields[2].strip(),
                    String.join(";", List.of(fields).subList(3, name)).strip(), fields[name].strip(),
                    fields[name + 1].strip(), LocalDateTime.parse(fields[name + 2].strip(), DATE_TIME),
                    decimal(fields[name + 3]), decimal(fields[name + 4]), decimal(fields[name + 5]),
                    decimal(fields[name + 6]), fields[name + 8].strip());
        } catch (DateTimeParseException | NumberFormatException e) {
            throw new InvalidReportException("Raport zmian cen: nieczytelna linia " + number + ".");
        }
    }

    private static BigDecimal decimal(String value) {
        return new BigDecimal(value.replaceAll("[\\s\\u00a0]", "").replace(',', '.'));
    }
}
