package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.dataentry.component.Measure;

/**
 * Sztuk w opakowaniu zbiorczym z nazwy pozycji faktury, bez modelu: „12SZT”, „A'6”, „X24” (bez miary za liczbą),
 * „12X500G” (wielopak), „/12/” (opis kartonu), „(3 op.)” (zestaw opakowań). Służy do sprawdzenia odpowiedzi modelu:
 * liczba z nazwy jest pewna, gdy nazwa podaje dokładnie jedną. Opis kartonu (wszystko poza wielopakiem) jest pewniejszy niż cena zakupu w kartotece,
 * bo ta bywa nieaktualna (papierosy „/10/” z ceną sprzed podwyżki dawały 12-13 paczek w kartonie).
 */
public final class PackCount {

    private static final String UNIT = "(?:KG|GR|G|ML|LTR|CL|L)(?![A-Z])";
    private static final List<Pattern> CARTON = List.of(
            Pattern.compile("(?<![\\d,])(\\d{1,4})\\s*SZT(?![A-Z])"),
            Pattern.compile("(?<![A-Z0-9])A\\s*['`’]\\s*(\\d{1,4})(?![\\d,])"),
            Pattern.compile("(?<![A-Z0-9,])[X×*]\\s*(\\d{1,4})(?![\\d,])(?!\\s*[.,]?\\d*\\s*" + UNIT + ")"),
            Pattern.compile("/\\s*(\\d{1,4})\\s*(?:SZT)?\\s*/"),
            // Zestaw kilku opakowań: „Zestaw promo (3 op.) Jaja przep.” (Czachorowski FS 1505/MAG/12/2026).
            Pattern.compile("(?<![\\d,])(\\d{1,4})\\s*OP(?:AK[A-Z]*)?(?![A-Z])"));
    /** Wielopak „12X500G”: może to być też jedna sztuka z kartoteki (zgrzewka jogurtów), więc słabszy od kartonu. */
    private static final Pattern MULTIPACK = Pattern
            .compile("(?<![\\d,])(\\d{1,4})\\s*[X×*]\\s*\\d+(?:[.,]\\d+)?\\s*" + UNIT);
    private static final int MIN = 2;
    private static final int MAX = 1000;
    /** O tyle cena sztuki może się różnić od poprzedniej. */
    private static final double PRICE_CHANGE = 0.3;

    private PackCount() {
    }

    /** Liczba sztuk z nazwy; {@code null}, gdy nazwa nie podaje żadnej albo podaje kilka różnych. */
    public static Integer fromName(String name) {
        Set<Integer> found = find(name, true);
        return found.size() == 1 ? found.iterator().next() : null;
    }

    /**
     * Liczba sztuk z opisu kartonu w nazwie („/10/”, „12SZT”, „A'6”, „X24”), bez wielopaku; {@code null}, gdy nazwa
     * nie podaje opisu kartonu albo cała nazwa podaje kilka różnych liczb.
     */
    public static Integer cartonFromName(String name) {
        Set<Integer> all = find(name, true);
        Set<Integer> carton = find(name, false);
        return all.size() == 1 && carton.size() == 1 ? carton.iterator().next() : null;
    }

    /**
     * Sztuk w jednostce z faktury po cenie: {@code unitNet} (cena jednostki) kontra {@code pieceNet} (cena sztuki
     * z przyjęcia albo kartoteki). Nazwa tylko potwierdza liczbę, gdy cena się zmieniła, bo sama myli („Baterie LR6/4/”,
     * „Jaja 30 szt.” to całe sprzedawane opakowania; na 82 pozycjach z przyjęciami z listopada i grudnia 2026 sama
     * nazwa myliła się 18 razy, cena ani razu). Bez nazwy iloraz od 3, bo dwa razy wyższa cena bywa końcem promocji.
     * {@code null}: nie wiadomo.
     */
    public static Integer fromPrices(BigDecimal unitNet, BigDecimal pieceNet, String name) {
        if (unitNet == null || unitNet.signum() <= 0 || pieceNet == null || pieceNet.signum() <= 0) {
            return null;
        }
        double ratio = unitNet.doubleValue() / pieceNet.doubleValue();
        if (Math.abs(ratio - 1) < PRICE_CHANGE) {
            return 1;
        }
        Integer named = fromName(name);
        if (named != null && Math.abs(ratio / named - 1) <= PRICE_CHANGE) {
            return named;
        }
        long pack = Math.round(ratio);
        return pack >= 3 && pack <= MAX && Math.abs(ratio - pack) / pack <= 0.05 ? (int) pack : null;
    }

    private static Set<Integer> find(String name, boolean withMultipack) {
        Set<Integer> found = new LinkedHashSet<>();
        if (name == null || name.isBlank()) {
            return found;
        }
        String text = Measure.plain(name);
        List<Pattern> patterns = new ArrayList<>(CARTON);
        if (withMultipack) {
            patterns.add(MULTIPACK);
        }
        for (Pattern pattern : patterns) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                int count = Integer.parseInt(matcher.group(1));
                if (count >= MIN && count <= MAX) {
                    found.add(count);
                }
            }
        }
        return found;
    }
}
