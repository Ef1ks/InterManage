package com.intermanage.backend.intake.component;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.intermanage.backend.dataentry.component.Measure;

/**
 * Sztuk w opakowaniu zbiorczym z nazwy pozycji faktury, bez modelu: „12SZT”, „A'6”, „X24” (bez miary za liczbą),
 * „12X500G” (wielopak), „/12/” (opis kartonu). Służy do sprawdzenia odpowiedzi modelu: liczba z nazwy jest pewna, gdy
 * nazwa podaje dokładnie jedną.
 */
public final class PackCount {

    private static final String UNIT = "(?:KG|GR|G|ML|LTR|CL|L)(?![A-Z])";
    private static final List<Pattern> PATTERNS = List.of(
            Pattern.compile("(?<![\\d,])(\\d{1,4})\\s*SZT(?![A-Z])"),
            Pattern.compile("(?<![A-Z0-9])A\\s*['`’]\\s*(\\d{1,4})(?![\\d,])"),
            Pattern.compile("(?<![A-Z0-9,])[X×*]\\s*(\\d{1,4})(?![\\d,])(?!\\s*[.,]?\\d*\\s*" + UNIT + ")"),
            Pattern.compile("(?<![\\d,])(\\d{1,4})\\s*[X×*]\\s*\\d+(?:[.,]\\d+)?\\s*" + UNIT),
            Pattern.compile("/\\s*(\\d{1,4})\\s*(?:SZT)?\\s*/"));
    private static final int MIN = 2;
    private static final int MAX = 1000;

    private PackCount() {
    }

    /** Liczba sztuk z nazwy; {@code null}, gdy nazwa nie podaje żadnej albo podaje kilka różnych. */
    public static Integer fromName(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String text = Measure.plain(name);
        Set<Integer> found = new LinkedHashSet<>();
        for (Pattern pattern : PATTERNS) {
            Matcher matcher = pattern.matcher(text);
            while (matcher.find()) {
                int count = Integer.parseInt(matcher.group(1));
                if (count >= MIN && count <= MAX) {
                    found.add(count);
                }
            }
        }
        return found.size() == 1 ? found.iterator().next() : null;
    }
}
