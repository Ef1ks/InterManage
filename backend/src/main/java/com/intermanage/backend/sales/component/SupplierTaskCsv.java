package com.intermanage.backend.sales.component;

import java.math.BigDecimal;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

/**
 * Plik zakupów jednego dostawcy (wzór „Szablon” z komentarzami): A1 numer dostawcy, A2 {@code PDV}, A3 rok, w czwartym
 * wierszu numery miesięcy od kolumny C, dalej wiersz na zadanie: numer sklepu, nazwa zadania i 12 kwot. Windows-1250,
 * średniki, CRLF i kropka dziesiętna, jak w przykładzie; miesiąc bez kwoty jest pusty.
 */
public final class SupplierTaskCsv {

    private static final String LINE_END = "\r\n";
    private static final String EMPTY_CELLS = ";".repeat(13);

    private SupplierTaskCsv() {
    }

    /** {@code months}: 12 kwot, {@code null} = pusta komórka. */
    public record Row(String taskName, List<BigDecimal> months) {
    }

    public static byte[] write(String supplierNumber, int year, String storeNumber, List<Row> rows) {
        StringBuilder text = new StringBuilder();
        text.append(supplierNumber).append(EMPTY_CELLS).append(LINE_END);
        text.append("PDV").append(EMPTY_CELLS).append(LINE_END);
        text.append(year).append(EMPTY_CELLS).append(LINE_END);
        text.append(";;").append(IntStream.rangeClosed(1, 12).mapToObj(String::valueOf)
                .collect(Collectors.joining(";"))).append(LINE_END);
        for (Row row : rows) {
            text.append(storeNumber).append(';').append(quote(row.taskName()));
            for (BigDecimal month : row.months()) {
                text.append(';').append(month == null ? "" : month.toPlainString());
            }
            text.append(LINE_END);
        }
        return text.toString().getBytes(TurnoverCsv.WINDOWS_1250);
    }

    private static String quote(String cell) {
        return cell.indexOf(';') < 0 && cell.indexOf('"') < 0 ? cell : '"' + cell.replace("\"", "\"\"") + '"';
    }
}
