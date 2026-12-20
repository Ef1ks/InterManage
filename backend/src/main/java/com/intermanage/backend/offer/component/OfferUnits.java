package com.intermanage.backend.offer.component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Przeliczenie ceny hurtowni na sztuki. Hurtownia zwykle podaje cenę za sztukę, ale pod tym samym EAN-em zdarza się:
 * <ul>
 * <li>zbiorcze opakowanie wobec naszej sztuki ({@code Aromat 12G A'24} za 26,16, opakowanie 1): cena dzielona;</li>
 * <li>sztuka z rozbitego wielopaku wobec naszego wielopaku ({@code Piwo /4*0.5L/}, jednostka {@code szt.} z kropką):
 * nasz artykuł to kilka sztuk;</li>
 * <li>cena za kilogram wobec naszego worka ({@code opak 25kg}).</li>
 * </ul>
 * Liczbę sztuk bierzemy z nazw, ale sama nazwa nie wystarcza ({@code Jajka A'10} to u obu jeden artykuł). Przeliczamy
 * tylko wtedy, gdy cena po przeliczeniu jest bliżej naszej ceny zakupu niż przed nim.
 */
public final class OfferUnits {

    private static final int MAX_PIECES = 2000;

    /** {@code A'24}, {@code A`20}, {@code A'3+1}, {@code A18}; {@code A4} to format papieru. */
    private static final Pattern PACK = Pattern
            .compile("(?<![\\p{L}\\p{N}])[aA](?:['’´`]\\s?(\\d{1,4})|(\\d{2,4}))(?:\\+(\\d{1,2}))?(?![\\p{L}\\p{N}])");
    private static final Pattern PIECES = Pattern.compile("(\\d{1,4})\\s*szt", Pattern.CASE_INSENSITIVE);
    /** {@code 4*0.5L}, {@code 8X14.5G}; wymiary w milimetrach nie pasują. */
    private static final Pattern MULTIPLE = Pattern
            .compile("(?<![\\d.,*xX])(\\d{1,3})\\s?[*xX]\\s?\\d+(?:[.,]\\d+)?\\s?(?:g|kg|ml|l)\\b", Pattern.CASE_INSENSITIVE);
    private static final Pattern KILOGRAMS = Pattern.compile("(\\d{1,3}(?:[.,]\\d+)?)\\s?kg\\b", Pattern.CASE_INSENSITIVE);

    /** {@code factor}: cena hurtowni razy tyle = cena naszego artykułu, który ma {@code articlePieces} sztuk. */
    public record Units(BigDecimal factor, int articlePieces) {
    }

    public static final Units SAME = new Units(BigDecimal.ONE, 1);

    private OfferUnits() {
    }

    /** {@code purchase}: nasza albo sąsiada cena zakupu artykułu; bez niej wierzymy tylko wyraźnemu {@code A'24}. */
    public static Units resolve(String name, String unit, BigDecimal price, BigDecimal packSize, BigDecimal purchase,
            List<String> articleNames) {
        if (price == null || price.signum() <= 0 || name == null) {
            return SAME;
        }
        boolean collective = packSize == null || packSize.compareTo(BigDecimal.ONE) <= 0;
        boolean split = "szt.".equalsIgnoreCase(unit);
        boolean kilograms = "kg".equalsIgnoreCase(unit);
        if (!collective && !split && !kilograms) {
            return SAME;
        }
        boolean compared = purchase != null && purchase.signum() > 0;
        Units best = SAME;
        double distance = compared ? distance(price, purchase) : 0;

        if (kilograms) {
            Matcher weight = KILOGRAMS.matcher(name);
            while (compared && !collective && weight.find()) {
                BigDecimal kilos = new BigDecimal(weight.group(1).replace(',', '.'));
                if (kilos.compareTo(packSize) == 0 && distance(price.multiply(kilos), purchase) < distance) {
                    return new Units(kilos, 1);
                }
            }
            return SAME;
        }
        if (!compared) {
            Matcher pack = PACK.matcher(name);
            return collective && pack.find() && usable(packCount(pack)) ? divided(packCount(pack)) : SAME;
        }
        Set<Integer> counts = counts(name);
        if (split) {
            articleNames.forEach(article -> counts.addAll(counts(article)));
        }
        for (int count : counts) {
            Units units = split ? new Units(BigDecimal.valueOf(count), count) : divided(count);
            double next = distance(price.multiply(units.factor()), purchase);
            if (next < distance) {
                best = units;
                distance = next;
            }
        }
        return best;
    }

    private static Units divided(int count) {
        return new Units(BigDecimal.ONE.divide(BigDecimal.valueOf(count), MathContext.DECIMAL64), 1);
    }

    /** Ile razy ceny się różnią, obojętnie w którą stronę. */
    private static double distance(BigDecimal price, BigDecimal purchase) {
        return Math.abs(Math.log(price.doubleValue() / purchase.doubleValue()));
    }

    private static Set<Integer> counts(String name) {
        Set<Integer> result = new HashSet<>();
        if (name == null) {
            return result;
        }
        Matcher pack = PACK.matcher(name);
        while (pack.find()) {
            result.add(packCount(pack));
        }
        for (Pattern pattern : List.of(PIECES, MULTIPLE)) {
            Matcher matcher = pattern.matcher(name);
            while (matcher.find()) {
                result.add(Integer.parseInt(matcher.group(1)));
            }
        }
        result.removeIf(count -> !usable(count));
        return result;
    }

    private static int packCount(Matcher pack) {
        int count = Integer.parseInt(pack.group(1) != null ? pack.group(1) : pack.group(2));
        return pack.group(3) == null ? count : count + Integer.parseInt(pack.group(3));
    }

    private static boolean usable(int count) {
        return count > 1 && count <= MAX_PIECES;
    }
}
