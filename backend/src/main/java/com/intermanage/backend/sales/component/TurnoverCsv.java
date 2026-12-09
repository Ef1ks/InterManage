package com.intermanage.backend.sales.component;

import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.common.exception.ApiException;

/**
 * Szablon pliku obrotów z dostawcami z portalu (CSV, zwykle Windows-1250 i średniki): kilka wierszy nagłówka (id,
 * miesiąc "lis.26" i nazwa, id kategorii, nazwy kategorii), potem wiersz dostawcy: id, nazwa, NIP i puste kolumny
 * kategorii. Wiersz nazw kategorii to ostatni wiersz przed pierwszym dostawcą; dostawca to wiersz z NIP-em (10 cyfr)
 * w trzeciej kolumnie.
 * <p>
 * Plik wraca w formacie szablonu, jak zapisuje go polski Excel (wzór od użytkownika z 4.12.2026): to samo kodowanie
 * i końce linii, kolumny oddzielone średnikami, kwota z przecinkiem dziesiętnym ({@code 1234,56}), a w cudzysłowie
 * tylko komórki ze średnikiem, cudzysłowem albo końcem linii.
 */
public final class TurnoverCsv {

    static final Charset WINDOWS_1250 = Charset.forName("windows-1250");
    private static final int NAME_COLUMN = 1;
    private static final int NIP_COLUMN = 2;
    private static final int FIRST_CATEGORY_COLUMN = 3;
    private static final Pattern MONTH = Pattern.compile(
            "^(sty|lut|mar|kwi|maj|cze|lip|sie|wrz|pa[źz]|lis|gru)[a-ząćęłńóśźż]*\\.?\\s*[-./]?\\s*(\\d{2}|\\d{4})$");
    private static final List<String> MONTHS =
            List.of("sty", "lut", "mar", "kwi", "maj", "cze", "lip", "sie", "wrz", "paz", "lis", "gru");

    private final Charset charset;
    private final boolean bom;
    private final String lineEnding;
    private final boolean trailingLineEnding;
    private final List<List<String>> rows;
    private final int namesRow;

    private TurnoverCsv(Charset charset, boolean bom, String lineEnding, boolean trailingLineEnding,
            List<List<String>> rows, int namesRow) {
        this.charset = charset;
        this.bom = bom;
        this.lineEnding = lineEnding;
        this.trailingLineEnding = trailingLineEnding;
        this.rows = rows;
        this.namesRow = namesRow;
    }

    /** Wiersz dostawcy: numer wiersza w pliku (od 0), nazwa i NIP (same cyfry). */
    public record SupplierRow(int row, String name, String nip) {
    }

    public static TurnoverCsv parse(byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            throw ApiException.badRequest("Plik jest pusty");
        }
        boolean bom = bytes.length >= 3 && (bytes[0] & 0xFF) == 0xEF && (bytes[1] & 0xFF) == 0xBB
                && (bytes[2] & 0xFF) == 0xBF;
        Charset charset = isUtf8(bytes) ? StandardCharsets.UTF_8 : WINDOWS_1250;
        String text = new String(bytes, charset);
        if (bom) {
            text = text.substring(1);
        }
        String lineEnding = text.contains("\r\n") ? "\r\n" : "\n";
        boolean trailing = text.endsWith("\n");
        int firstBreak = text.indexOf('\n');
        String firstLine = firstBreak < 0 ? text : text.substring(0, firstBreak);
        // Szablon z portalu ma średniki; plik oddany przez nas (przecinki) też da się wgrać ponownie.
        char separator = count(firstLine, ';') > count(firstLine, ',')
                || count(firstLine, ';') == count(firstLine, ',') && count(text, ';') >= count(text, ',') ? ';' : ',';
        List<List<String>> rows = split(text, separator);
        int firstSupplier = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (nip(rows.get(i)) != null) {
                firstSupplier = i;
                break;
            }
        }
        if (firstSupplier < 1) {
            throw ApiException.badRequest(
                    "To nie jest szablon obrotów: brak wierszy dostawców z NIP-em w trzeciej kolumnie i nagłówka kategorii");
        }
        return new TurnoverCsv(charset, bom, lineEnding, trailing, rows, firstSupplier - 1);
    }

    /** Kolumny kategorii (od czwartej) z nazwą z wiersza nazw, w kolejności pliku. */
    public Map<Integer, String> categoryColumns() {
        Map<Integer, String> columns = new LinkedHashMap<>();
        List<String> names = rows.get(namesRow);
        for (int i = FIRST_CATEGORY_COLUMN; i < names.size(); i++) {
            String name = names.get(i).strip();
            if (!name.isEmpty()) {
                columns.put(i, name);
            }
        }
        return columns;
    }

    public List<SupplierRow> suppliers() {
        List<SupplierRow> suppliers = new ArrayList<>();
        for (int i = namesRow + 1; i < rows.size(); i++) {
            String nip = nip(rows.get(i));
            if (nip != null) {
                List<String> row = rows.get(i);
                suppliers.add(new SupplierRow(i, row.size() > NAME_COLUMN ? row.get(NAME_COLUMN).strip() : "", nip));
            }
        }
        return suppliers;
    }

    /** Miesiąc z nagłówka (np. "lis.26" = listopad 2026), {@code null}, gdy go nie ma. */
    public YearMonth month() {
        for (int i = 0; i < namesRow; i++) {
            for (String cell : rows.get(i)) {
                YearMonth month = parseMonth(cell);
                if (month != null) {
                    return month;
                }
            }
        }
        return null;
    }

    static YearMonth parseMonth(String cell) {
        Matcher matcher = MONTH.matcher(cell.strip().toLowerCase(Locale.ROOT));
        if (!matcher.matches()) {
            return null;
        }
        int month = MONTHS.indexOf(matcher.group(1).replace('ź', 'z')) + 1;
        int year = Integer.parseInt(matcher.group(2));
        return YearMonth.of(year < 100 ? 2000 + year : year, month);
    }

    /** Komórka pliku (pusta, gdy wiersz jest krótszy). */
    public String cell(int row, int column) {
        List<String> cells = rows.get(row);
        return column < cells.size() ? cells.get(column) : "";
    }

    /** Wpisuje kwotę (dwa miejsca, przecinek dziesiętny) w komórkę; {@code null} czyści komórkę. */
    public void set(int row, int column, BigDecimal value) {
        List<String> cells = rows.get(row);
        while (cells.size() <= column) {
            cells.add("");
        }
        cells.set(column, value == null ? "" : value.setScale(2, RoundingMode.HALF_UP).toPlainString().replace('.', ','));
    }

    /** Plik ze średnikami, w kodowaniu i z końcami linii szablonu. */
    public byte[] write() {
        StringBuilder text = new StringBuilder();
        for (int i = 0; i < rows.size(); i++) {
            if (i > 0) {
                text.append(lineEnding);
            }
            List<String> cells = rows.get(i);
            for (int j = 0; j < cells.size(); j++) {
                if (j > 0) {
                    text.append(';');
                }
                text.append(quote(cells.get(j)));
            }
        }
        if (trailingLineEnding) {
            text.append(lineEnding);
        }
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        if (bom) {
            out.writeBytes(new byte[] {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF});
        }
        out.writeBytes(text.toString().getBytes(charset));
        return out.toByteArray();
    }

    private static String quote(String cell) {
        if (cell.indexOf(';') < 0 && cell.indexOf('"') < 0 && cell.indexOf('\n') < 0 && cell.indexOf('\r') < 0) {
            return cell;
        }
        return '"' + cell.replace("\"", "\"\"") + '"';
    }

    private static String nip(List<String> row) {
        if (row.size() <= NIP_COLUMN) {
            return null;
        }
        String digits = row.get(NIP_COLUMN).replaceAll("[\\s-]", "");
        if (digits.regionMatches(true, 0, "PL", 0, 2)) {
            digits = digits.substring(2);
        }
        return digits.matches("\\d{10}") ? digits : null;
    }

    private static boolean isUtf8(byte[] bytes) {
        try {
            StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes));
            return true;
        } catch (CharacterCodingException e) {
            return false;
        }
    }

    private static int count(String text, char c) {
        int count = 0;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == c) {
                count++;
            }
        }
        return count;
    }

    /** Wiersze CSV z cudzysłowami jak w RFC 4180; końcowy pusty wiersz pomija. */
    private static List<List<String>> split(String text, char separator) {
        List<List<String>> rows = new ArrayList<>();
        List<String> row = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        boolean quoted = false;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    cell.append(c);
                }
            } else if (c == '"' && cell.isEmpty()) {
                quoted = true;
            } else if (c == separator) {
                row.add(cell.toString());
                cell.setLength(0);
            } else if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
                // koniec linii obsłuży '\n'
            } else if (c == '\n') {
                row.add(cell.toString());
                cell.setLength(0);
                rows.add(row);
                row = new ArrayList<>();
            } else {
                cell.append(c);
            }
        }
        if (!cell.isEmpty() || !row.isEmpty()) {
            row.add(cell.toString());
            rows.add(row);
        }
        return rows;
    }
}
