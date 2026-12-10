package com.intermanage.backend.intake.component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.dataentry.component.Measure;

/**
 * Sztuk w opakowaniu zbiorczym z nazwy pozycji faktury, bez modelu: „12SZT”, „A'6”, „X24” (bez miary za liczbą),
 * „12X500G” (wielopak), „/12/” (opis kartonu). Służy do sprawdzenia odpowiedzi modelu: liczba z nazwy jest pewna, gdy
 * nazwa podaje dokładnie jedną. Opis kartonu (wszystko poza wielopakiem) jest pewniejszy niż cena zakupu w kartotece,
 * bo ta bywa nieaktualna (papierosy „/10/” z ceną sprzed podwyżki dawały 12-13 paczek w kartonie).
 */
public final class PackCount {

    private static final String UNIT = "(?:KG|GR|G|ML|LTR|CL|L)(?![A-Z])";
    private static final List<Pattern> CARTON = List.of(
            Pattern.compile("(?<![\\d,])(\\d{1,4})\\s*SZT(?![A-Z])"),
            Pattern.compile("(?<![A-Z0-9])A\\s*['`’]\\s*(\\d{1,4})(?![\\d,])"),
            Pattern.compile("(?<![A-Z0-9,])[X×*]\\s*(\\d{1,4})(?![\\d,])(?!\\s*[.,]?\\d*\\s*" + UNIT + ")"),
            Pattern.compile("/\\s*(\\d{1,4})\\s*(?:SZT)?\\s*/"));
    /** Wielopak „12X500G”: może to być też jedna sztuka z kartoteki (zgrzewka jogurtów), więc słabszy od kartonu. */
    private static final Pattern MULTIPACK = Pattern
            .compile("(?<![\\d,])(\\d{1,4})\\s*[X×*]\\s*\\d+(?:[.,]\\d+)?\\s*" + UNIT);
    private static final int MIN = 2;
    private static final int MAX = 1000;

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
