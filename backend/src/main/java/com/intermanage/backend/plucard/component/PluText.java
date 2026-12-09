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

    /**
     * Zestaw z etykiety: skład, a za nim wartości odżywcze, w jednej linii do {@link #COMPOSITION_LENGTH}. Skład ma
     * pierwszeństwo (alergeny); wartości odżywcze dostają resztę miejsca i są ucinane po całej pozycji (na przecinku
     * albo średniku), a gdy nie zmieści się żadna, odpadają.
     */
    public static String composition(String composition, String nutrition) {
        String ingredients = clean(composition, COMPOSITION_LENGTH);
        String values = clean(nutrition, Integer.MAX_VALUE);
        if (values == null) {
            return ingredients;
        }
        if (ingredients == null) {
            return wholeEntries(values, COMPOSITION_LENGTH);
        }
        if (!ingredients.endsWith(".")) {
            ingredients += ".";
        }
        String rest = wholeEntries(values, COMPOSITION_LENGTH - ingredients.length() - 1);
        return rest == null ? ingredients : ingredients + " " + rest;
    }

    private static String wholeEntries(String text, int maxLength) {
        if (text.length() <= maxLength) {
            return text;
        }
        if (maxLength <= 0) {
            return null;
        }
        int cut = Math.max(text.lastIndexOf(',', maxLength), text.lastIndexOf(';', maxLength));
        // Sam nagłówek („Wartosc odzywcza w 100 g:”) bez żadnej pozycji nic nie mówi.
        int header = text.indexOf(':');
        return cut > header + 1 ? text.substring(0, cut).strip() : null;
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
