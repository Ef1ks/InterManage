package com.intermanage.backend.dataentry.component;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Nazwa nowego artykułu od modelu: bez napisu o kaucji i bez marki, bo kaucja to osobna informacja przy pozycji, a marka
 * ma swoją kolumnę. Model mimo zasad potrafi je zostawić, więc sprawdzamy to tutaj. Napoje i alkohol dostają potem markę
 * z przodu, gdy jest na nią miejsce ({@link #withBrand}).
 */
public final class ArticleName {

    /**
     * KAUCJA, +KAUCJA, Z KAUCJA, KAUC, SYSTEM KAUCYJNY, DRS (system kaucyjny, „PUSZKA_DRS”); KAUCZUK to nie kaucja.
     * Grupa 1: BEZ KAUCJI.
     */
    private static final Pattern DEPOSIT = Pattern.compile(
            "(?:\\+\\s*)?(?<![A-Z0-9])(?:(BEZ)\\s+|(?:Z|SYSTEM)\\s+)?(?:KAUC(?!Z)[A-Z]*|DRS)(?![A-Z0-9])");

    /** Słowo z samych liter (po {@link Measure#plain}). */
    private static final Pattern LETTERS = Pattern.compile("[A-Z]+");
    private static final Pattern WORD = Pattern.compile("[^A-Z]+");
    /** Krótszych słów nie poprawiamy, bo za łatwo o przypadkowe dopasowanie. */
    private static final int MIN_FIXED_WORD = 3;
    /** Do tylu liter (i kropki) skraca się długie słowo w {@link #fit}. */
    private static final int SHORT_WORD = 4;

    private ArticleName() {
    }

    /** Czy nazwa z faktury mówi, że artykuł ma kaucję ("BEZ KAUCJI" się nie liczy). */
    public static boolean mentionsDeposit(String name) {
        if (name == null) {
            return false;
        }
        Matcher matcher = DEPOSIT.matcher(Measure.plain(name));
        while (matcher.find()) {
            if (matcher.group(1) == null) {
                return true;
            }
        }
        return false;
    }

    /**
     * Nazwa jak z {@link Measure#normalizeName} bez kaucji i marki. Gdy z nazwy nie zostałoby nic poza miarą (np. sama
     * marka), dane słowa zostają.
     */
    public static String clean(String name, String brand, Measure measure) {
        String plain = Measure.plain(name == null ? "" : name);
        String withoutDeposit = DEPOSIT.matcher(plain).replaceAll(" ");
        String text = hasWords(withoutDeposit, measure) ? withoutDeposit : plain;
        String withoutBrand = withoutBrand(text, brand);
        return Measure.normalizeName(hasWords(withoutBrand, measure) ? withoutBrand : text, measure);
    }

    /**
     * Nazwa od modelu z pisownią słów z faktury: model, który ma pisać bez polskich znaków, zgaduje wymowę zamiast zdjąć
     * ogonek (ŻUREK -> RZUREK, MÓJ -> MUJ, HERBATA -> CHERBATA). Słowo, które różni się od słowa z faktury tylko taką
     * zamianą (RZ/Z, CH/H, U/O), dostaje pisownię z faktury. Wynik ma wielkie litery bez znaków diakrytycznych.
     */
    public static String spelledAsInvoice(String name, String invoiceName) {
        String plain = Measure.plain(name == null ? "" : name);
        if (invoiceName == null || invoiceName.isBlank()) {
            return plain;
        }
        Map<String, String> invoiceWords = new HashMap<>();
        for (String word : WORD.split(Measure.plain(invoiceName))) {
            if (word.length() >= MIN_FIXED_WORD) {
                invoiceWords.putIfAbsent(soundKey(word), word);
            }
        }
        Matcher matcher = LETTERS.matcher(plain);
        StringBuilder result = new StringBuilder();
        while (matcher.find()) {
            String word = matcher.group();
            String invoiceWord = word.length() >= MIN_FIXED_WORD ? invoiceWords.get(soundKey(word)) : null;
            matcher.appendReplacement(result, Matcher.quoteReplacement(invoiceWord != null ? invoiceWord : word));
        }
        matcher.appendTail(result);
        return result.toString();
    }

    /**
     * Nazwa skrócona do {@code limit} znaków bez modelu (model jej nie skrócił albo nie odpowiedział): miara z końca
     * zostaje, najdłuższe słowa z samych liter skracają się po kolei do {@value #SHORT_WORD} liter, a gdy to nie
     * wystarczy, odpadają ostatnie słowa opisu. Nazwa nigdy nie ma kropek (2026-12-11: skróty „KREM.” i kropki z
     * faktury wchodziły do nazwy nowego artykułu): ułamek dostaje przecinek, reszta kropek spację.
     */
    public static String fit(String name, Measure measure, int limit) {
        if (name == null) {
            return null;
        }
        String text = withoutDots(name).strip().replaceAll("\\s+", " ");
        if (text.length() <= limit) {
            return text;
        }
        String label = measure != null ? measure.label() : "";
        boolean withLabel = !label.isEmpty() && text.endsWith(" " + label);
        String body = withLabel ? text.substring(0, text.length() - label.length()).strip() : text;
        int room = withLabel ? limit - label.length() - 1 : limit;
        if (room < SHORT_WORD + 1) {
            return text.substring(0, limit).strip();
        }
        List<String> words = new ArrayList<>(Arrays.asList(body.split(" ")));
        while (words.size() > 1 && String.join(" ", words).length() > room) {
            int longest = -1;
            for (int i = 0; i < words.size(); i++) {
                String word = words.get(i);
                if (word.length() > SHORT_WORD && LETTERS.matcher(word).matches()
                        && (longest < 0 || word.length() > words.get(longest).length())) {
                    longest = i;
                }
            }
            if (longest < 0) {
                break;
            }
            words.set(longest, words.get(longest).substring(0, SHORT_WORD));
        }
        while (String.join(" ", words).length() > room && words.size() > 1) {
            words.removeLast();
        }
        String fitted = String.join(" ", words);
        if (fitted.length() > room) {
            fitted = fitted.substring(0, room).strip();
        }
        return withLabel ? fitted + " " + label : fitted;
    }

    /**
     * Nazwa z marką na początku ({@code COCA COLA ZERO 500ML}), gdy razem mieszczą się w {@code limit} znakach; inaczej
     * nazwa bez zmian. Nazwy, która już ma markę (całe słowa), nie zmienia.
     */
    public static String withBrand(String name, String brand, int limit) {
        if (name == null || name.isBlank() || brand == null) {
            return name;
        }
        String label = Measure.plain(brand).replaceAll("[^A-Z0-9&'-]+", " ").replaceAll("\\s+", " ").strip();
        if (label.isEmpty() || label.equals("-") || !withoutBrand(name, brand).equals(name)) {
            return name;
        }
        String branded = label + " " + name.strip();
        return branded.length() <= limit ? branded : name;
    }

    /** Bez kropek: 1.5L → 1,5L, „KR. POCH.” → „KR POCH”. */
    public static String withoutDots(String name) {
        return name == null ? null
                : name.replaceAll("(\\d)\\.(\\d)", "$1,$2").replace('.', ' ').replaceAll("\\s+", " ").strip();
    }

    /** Słowo z zamianami, które model robi zamiast zdjęcia ogonka, sprowadzonymi do jednej postaci. */
    private static String soundKey(String word) {
        return word.replace("RZ", "Z").replace("CH", "H").replace('U', 'O');
    }

    /** Marka jako całe słowa, bez względu na znaki między nimi (COCA-COLA i COCA COLA). */
    private static String withoutBrand(String text, String brand) {
        if (brand == null) {
            return text;
        }
        List<String> words = Arrays.stream(Measure.plain(brand).split("[^A-Z0-9]+")).filter(word -> !word.isEmpty())
                .map(Pattern::quote).toList();
        if (words.isEmpty()) {
            return text;
        }
        return Pattern.compile("(?<![A-Z0-9])" + String.join("[^A-Z0-9]*", words) + "(?![A-Z0-9])").matcher(text)
                .replaceAll(" ");
    }

    private static boolean hasWords(String name, Measure measure) {
        String normalized = Measure.normalizeName(name, measure);
        return !normalized.isEmpty() && !normalized.equals(measure.label());
    }
}
