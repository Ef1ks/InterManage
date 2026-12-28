package com.intermanage.backend.dataentry.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.common.component.ProtoFile;
import com.intermanage.backend.common.exception.ApiException;

/**
 * Plik INVENTAIRE dla programu sklepu ({@code INVENTAIRE_20261227_215554_<znacznik>_<login>.Traite0}, wzór z programu
 * sklepu): w linii EAN na 13 znakach ({@link PriceControlFile#ean}) i zaraz za nim policzona ilość
 * w tysięcznych na 8 cyfrach ({@code 5903895642483} + {@code 00024000} = 24 szt., 0,5 kg = {@code 00000500}), CRLF.
 * W nazwie czas zapisu (Europe/Warsaw), znacznik jak w protokołach ({@link ProtoFile#protocolStation}, w pliku
 * z programu sklepu jest tu login), po którym makro znajduje plik w historii przenośnego, i login osoby, która zapisuje.
 * Ten sam EAN jest w pliku raz, z ilością razem.
 */
public final class InventoryFile {

    public static final String CONTENT_TYPE = "text/plain;charset=US-ASCII";
    /** Najwięcej, ile mieści 8 cyfr w tysięcznych. */
    public static final BigDecimal MAX_QUANTITY = new BigDecimal("99999.999");

    private static final ZoneId STORE_ZONE = ZoneId.of("Europe/Warsaw");
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");

    private static final Pattern NAME = Pattern.compile(
            "INVENTAIRE_\\d{8}_\\d{6}_(" + ProtoFile.STATION_PREFIX + "[A-Z2-9]{6})_[A-Za-z0-9]+\\.Traite0");

    public record Line(String ean, BigDecimal quantity) {
    }

    private InventoryFile() {
    }

    public static String fileName(String username) {
        return "INVENTAIRE_" + ZonedDateTime.now(STORE_ZONE).format(TIME) + "_" + ProtoFile.protocolStation() + "_"
                + ProtoFile.loginPart(username) + ".Traite0";
    }

    /** Znacznik z nazwy pliku albo {@code null} (plik sprzed 27.12.2026 albo nie nasz). */
    public static String station(String fileName) {
        Matcher match = NAME.matcher(fileName == null ? "" : fileName);
        return match.matches() ? match.group(1) : null;
    }

    /** Inwentaryzacja bez jednej pozycji zostawiłaby zły stan, więc zły kod albo ilość odrzuca cały plik. */
    public static byte[] content(List<Line> lines) {
        if (lines.isEmpty()) {
            throw ApiException.badRequest("Inwentaryzacja nie ma artykułów z EAN-em");
        }
        Map<String, BigDecimal> counted = new LinkedHashMap<>();
        for (Line line : lines) {
            String ean = PriceControlFile.ean(line.ean());
            if (ean == null) {
                throw ApiException.badRequest("Kod " + line.ean() + " nie jest EAN-em");
            }
            if (line.quantity() == null) {
                throw ApiException.badRequest("Brak ilości przy EAN " + ean);
            }
            counted.merge(ean, line.quantity(), BigDecimal::add);
        }
        StringBuilder text = new StringBuilder();
        counted.forEach((ean, quantity) -> {
            if (quantity.signum() < 0 || quantity.compareTo(MAX_QUANTITY) > 0) {
                throw ApiException.badRequest("Ilość w inwentaryzacji to od 0 do 99 999,999 (EAN " + ean + ")");
            }
            long thousandths = quantity.movePointRight(3).setScale(0, RoundingMode.HALF_UP).longValueExact();
            text.append(ean).append(String.format("%08d", thousandths)).append("\r\n");
        });
        return text.toString().getBytes(StandardCharsets.US_ASCII);
    }
}
