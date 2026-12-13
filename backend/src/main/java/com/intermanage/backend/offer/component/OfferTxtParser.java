package com.intermanage.backend.offer.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Oferta hurtowni w pliku tekstowym: jedna pozycja w wierszu {@code Linia:Nazwa{…}Kod{EAN}Vat{23}Jm{szt}…
 * Cena{n26.99}…IleWOpak{12.00}CenaSp{b0.00}}. Cena z literą {@code n} jest netto, z {@code b} brutto (netto liczymy
 * ze stawki VAT); {@code CenaSp} to sugerowana cena sprzedaży brutto (0 = brak). Plik przychodzi w kodowaniu DOS
 * (CP852: „W˘dka” w Windows-1250 to „Wódka”), ale rozpoznajemy też UTF-8 i Windows-1250. Z końca nazwy bierzemy
 * numer towaru hurtowni ({@code /52716/}), a słowo KAUCJA oznacza towar z kaucją. Inne wiersze (nagłówek) pomijamy.
 */
public final class OfferTxtParser {

    /** Pozycja oferty. Ceny i ilości mogą być puste, gdy pole było puste albo nie dało się go odczytać. */
    public record Line(int position, String name, String ean, String supplierCode, BigDecimal vatRate, String unit,
            BigDecimal netPrice, BigDecimal packSize, BigDecimal salePriceGross, boolean deposit) {
    }

    private static final String PREFIX = "Linia:";
    private static final Pattern FIELD = Pattern.compile("(\\w+)\\{([^}]*)}");
    private static final Pattern SUPPLIER_CODE = Pattern.compile("\\s*/\\s*([0-9][0-9-]*)\\s*/?\\s*$");
    private static final Pattern DEPOSIT = Pattern.compile("(?iu)(?<!\\p{L})KAUCJA(?!\\p{L})");
    private static final Pattern POLISH = Pattern.compile("[ąćęłńóśźżĄĆĘŁŃÓŚŹŻ]");
    private static final List<Charset> LEGACY = List.of(Charset.forName("IBM852"), Charset.forName("windows-1250"),
            StandardCharsets.ISO_8859_1);

    private OfferTxtParser() {
    }

    /** Czy plik ma choć jedną pozycję oferty w tym formacie. */
    public static boolean isOffer(byte[] content) {
        return !parse(content).isEmpty();
    }

    public static List<Line> parse(byte[] content) {
        String text = decode(content);
        List<Line> lines = new ArrayList<>();
        for (String row : text.split("\\R")) {
            String line = row.strip();
            if (!line.startsWith(PREFIX)) {
                continue;
            }
            Map<String, String> fields = new HashMap<>();
            Matcher matcher = FIELD.matcher(line.substring(PREFIX.length()));
            while (matcher.find()) {
                fields.putIfAbsent(matcher.group(1).toLowerCase(), matcher.group(2).strip());
            }
            String rawName = fields.getOrDefault("nazwa", "").replaceAll("\\s+", " ").strip();
            if (rawName.isEmpty()) {
                continue;
            }
            String supplierCode = null;
            String name = rawName;
            Matcher code = SUPPLIER_CODE.matcher(rawName);
            if (code.find() && code.start() > 0) {
                supplierCode = code.group(1);
                name = rawName.substring(0, code.start()).strip();
            }
            BigDecimal vat = number(fields.get("vat"));
            lines.add(new Line(lines.size() + 1, truncate(name, 500), ean(fields.get("kod")),
                    truncate(supplierCode, 40), vat, truncate(blankToNull(fields.get("jm")), 20),
                    netPrice(fields.get("cena"), vat), number(fields.get("ilewopak")),
                    positive(price(fields.get("cenasp"))), DEPOSIT.matcher(rawName).find()));
        }
        return lines;
    }

    /** UTF-8, gdy plik się w nim poprawnie czyta; inaczej kodowanie, w którym wychodzi najwięcej polskich liter. */
    static String decode(byte[] content) {
        try {
            return StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(content)).toString();
        } catch (CharacterCodingException e) {
            String best = null;
            long bestScore = -1;
            for (Charset charset : LEGACY) {
                String text = new String(content, charset);
                long score = POLISH.matcher(text).results().count();
                if (score > bestScore) {
                    best = text;
                    bestScore = score;
                }
            }
            return best;
        }
    }

    private static String ean(String value) {
        if (value == null) {
            return null;
        }
        String digits = value.replaceAll("\\s", "");
        return digits.matches("\\d{8,14}") ? digits : null;
    }

    /** Cena netto: z {@code b} (brutto) liczona ze stawki VAT, bez stawki zostaje pusta. */
    private static BigDecimal netPrice(String value, BigDecimal vat) {
        BigDecimal price = price(value);
        if (price == null || value == null || !value.strip().toLowerCase().startsWith("b")) {
            return price;
        }
        if (vat == null) {
            return null;
        }
        return price.multiply(BigDecimal.valueOf(100))
                .divide(BigDecimal.valueOf(100).add(vat), 4, RoundingMode.HALF_UP);
    }

    private static BigDecimal price(String value) {
        if (value == null) {
            return null;
        }
        String stripped = value.strip();
        if (!stripped.isEmpty() && Character.isLetter(stripped.charAt(0))) {
            stripped = stripped.substring(1);
        }
        return number(stripped);
    }

    private static BigDecimal number(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return new BigDecimal(value.strip().replace(',', '.').replace(" ", ""));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static BigDecimal positive(BigDecimal value) {
        return value != null && value.signum() > 0 ? value : null;
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }
}
