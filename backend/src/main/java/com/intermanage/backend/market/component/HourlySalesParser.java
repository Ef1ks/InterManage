package com.intermanage.backend.market.component;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.PdfCells;
import com.intermanage.backend.common.exception.InvalidReportException;

/**
 * Czyta „Raport godzinowy o sprzedaży” (521) z programu kasowego Market, wydrukowany do PDF. Wiersz to kolejno godziny
 * „13 - 14”, klienci „187 (6)” i cztery liczby: produkty na paragon, pozycje na paragon, średni koszyk i sprzedaż
 * brutto. Font wydruku gubi polskie litery, więc rozpoznajemy tylko to, co stoi bez nich. Raport bez godzin to dzień
 * bez sprzedaży. Suma godzin musi się zgadzać z podsumowaniem (klienci, netto + VAT), inaczej plik jest odrzucony:
 * lepszy brak danych niż złe.
 */
@Component
public class HourlySalesParser {

    public record Hour(int hour, int customers, BigDecimal gross) {
    }

    public record Report(LocalDate from, LocalDate to, List<Hour> hours) {
    }

    private static final String NUMBER = "(-?\\d[\\d ]*\\.\\d{2})";
    private static final Pattern PERIOD = Pattern
            .compile("Data pocz\\S*\\s*:\\s*(\\d{2}\\.\\d{2}\\.\\d{4})\\s*,\\s*Data ko\\S*\\s*:\\s*(\\d{2}\\.\\d{2}\\.\\d{4})");
    private static final Pattern HOUR = Pattern.compile("^(\\d{1,2})\\s*-\\s*(\\d{1,2})$");
    private static final Pattern CUSTOMERS = Pattern.compile("^(\\d+)\\s*\\(\\s*\\d+\\s*\\)$");
    private static final Pattern DECIMAL = Pattern.compile("^-?\\d+[.,]\\d{2}$");
    private static final Pattern TOTAL = Pattern.compile("(?m)^(\\d+)$");
    private static final Pattern NET = Pattern.compile("netto\\s*:\\s*" + NUMBER);
    private static final Pattern VAT = Pattern.compile("VAT\\s*:\\s*" + NUMBER);
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final BigDecimal TOLERANCE = new BigDecimal("0.05");

    public Report parse(Path file) throws IOException, InvalidReportException {
        if (!PdfCells.isPdf(file)) {
            throw new InvalidReportException("Raport godzinowy z Marketu nie jest plikiem PDF.");
        }
        List<String> cells = new ArrayList<>();
        try {
            PdfCells.read(file, (page, pageCount, found) -> found.forEach(cell -> cells.add(cell.text().strip())));
        } catch (RuntimeException e) {
            throw new InvalidReportException("Nie udało się odczytać raportu godzinowego z Marketu.");
        }
        return read(cells);
    }

    /** Napisy wydruku w kolejności z pliku. */
    static Report read(List<String> cells) throws InvalidReportException {
        String text = String.join("\n", cells);
        Matcher period = PERIOD.matcher(text);
        if (!period.find()) {
            throw new InvalidReportException("To nie jest raport godzinowy z Marketu (brak dat).");
        }
        List<Hour> hours = new ArrayList<>();
        Set<Integer> seen = new HashSet<>();
        int index = 0;
        while (index < cells.size()) {
            Matcher hour = HOUR.matcher(cells.get(index));
            if (!hour.matches()) {
                index++;
                continue;
            }
            int start = Integer.parseInt(hour.group(1));
            Integer customers = null;
            List<BigDecimal> numbers = new ArrayList<>();
            for (index++; index < cells.size() && !HOUR.matcher(cells.get(index)).matches() && numbers.size() < 4; index++) {
                String cell = cells.get(index);
                Matcher count = CUSTOMERS.matcher(cell);
                if (count.matches()) {
                    customers = Integer.valueOf(count.group(1));
                } else if (DECIMAL.matcher(cell).matches()) {
                    numbers.add(new BigDecimal(cell.replace(',', '.')));
                }
            }
            if (customers == null || numbers.size() != 4 || start > 23 || !seen.add(start)) {
                throw new InvalidReportException("Nieczytelny wiersz raportu godzinowego: godzina " + hour.group() + ".");
            }
            hours.add(new Hour(start, customers, numbers.getLast()));
        }
        checkTotals(text, hours);
        return new Report(LocalDate.parse(period.group(1), DATE), LocalDate.parse(period.group(2), DATE),
                List.copyOf(hours));
    }

    private static void checkTotals(String text, List<Hour> hours) throws InvalidReportException {
        BigDecimal net = find(NET, text);
        BigDecimal vat = find(VAT, text);
        if (net == null || vat == null) {
            if (hours.isEmpty()) {
                return;
            }
            throw new InvalidReportException("Raport godzinowy z Marketu nie ma podsumowania.");
        }
        BigDecimal gross = hours.stream().map(Hour::gross).reduce(BigDecimal.ZERO, BigDecimal::add);
        if (gross.subtract(net.add(vat)).abs().compareTo(TOLERANCE) > 0) {
            throw new InvalidReportException("Suma godzin (" + gross + " zł) nie zgadza się z podsumowaniem raportu ("
                    + net.add(vat) + " zł).");
        }
        int customers = hours.stream().mapToInt(Hour::customers).sum();
        if (TOTAL.matcher(text).results().noneMatch(total -> total.group(1).equals(String.valueOf(customers)))) {
            throw new InvalidReportException("Suma klientów (" + customers + ") nie zgadza się z podsumowaniem raportu.");
        }
    }

    private static BigDecimal find(Pattern pattern, String text) {
        Matcher match = pattern.matcher(text);
        return match.find() ? new BigDecimal(match.group(1).replace(" ", "")) : null;
    }
}
