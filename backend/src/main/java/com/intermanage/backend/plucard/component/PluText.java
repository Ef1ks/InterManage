package com.intermanage.backend.plucard.component;

import java.text.Normalizer;
import java.util.regex.Pattern;

/**
 * Tekst na Kartę PLU i etykietę wagi (ustalenie z 4.12.2026): bez polskich liter, enterów i nietypowych znaków, jedna
 * linia ze spacjami, przycięta do limitu wagi na granicy słowa. Kreska {@code |} rozdzieliłaby linię makra, więc
 * znika zawsze.
 */
public final class PluText {

    public static final int COMPOSITION_LENGTH = 500;
    public static final int PRODUCER_LENGTH = 100;
    public static final int STORAGE_LENGTH = 100;

    private static final Pattern DEGREES = Pattern.compile("\\s*°\\s*C\\b");
    private static final Pattern MARKS = Pattern.compile("\\p{M}+");
    private static final Pattern NOT_ALLOWED = Pattern.compile("[^A-Za-z0-9 .,;:()%/+\\-'\"*&!?]");
    private static final Pattern SPACES = Pattern.compile(" {2,}");
    private static final Pattern SPACE_BEFORE_MARK = Pattern.compile(" ([.,;:)%])");
    private static final Pattern SPACE_AFTER_BRACKET = Pattern.compile("\\( ");

    private PluText() {
    }

    /** Tekst gotowy do wpisania albo {@code null}, gdy nic nie zostało. */
    public static String clean(String text, int maxLength) {
        if (text == null) {
            return null;
        }
        String value = DEGREES.matcher(text).replaceAll(" st. C").replace("°", " st.")
                .replace('ł', 'l').replace('Ł', 'L');
        value = MARKS.matcher(Normalizer.normalize(value, Normalizer.Form.NFD)).replaceAll("");
        value = value.replaceAll("\\s", " ");
        value = NOT_ALLOWED.matcher(value).replaceAll(" ");
        value = SPACES.matcher(value).replaceAll(" ");
        value = SPACE_BEFORE_MARK.matcher(value).replaceAll("$1");
        value = SPACE_AFTER_BRACKET.matcher(value).replaceAll("(").strip();
        if (value.length() > maxLength) {
            int cut = value.lastIndexOf(' ', maxLength);
            value = (cut > maxLength / 2 ? value.substring(0, cut) : value.substring(0, maxLength))
                    .replaceAll("[ ,;:(\\-]+$", "");
        }
        return value.isEmpty() ? null : value;
    }
}
