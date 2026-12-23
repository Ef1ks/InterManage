package com.intermanage.backend.transfernote.component;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Podobieństwo nazwy z kartki do nazwy z kartoteki (skróty, wielkie litery, bez polskich znaków). Pewna jest tylko
 * nazwa z tymi samymi słowami; reszta to podpowiedzi do wyboru.
 */
public final class NameSimilarity {

    private static final double PREFIX = 0.9;
    private static final double MIN_WORD = 0.7;
    private static final double EXTRA_WORD_COST = 0.03;

    private NameSimilarity() {
    }

    public static List<String> words(String text) {
        if (text == null) {
            return List.of();
        }
        String plain = Normalizer.normalize(text.toLowerCase(Locale.ROOT).replace('ł', 'l'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").replaceAll("[^a-z0-9]+", " ").strip();
        return plain.isEmpty() ? List.of() : Arrays.asList(plain.split(" "));
    }

    /** Te same słowa, kolejność bez znaczenia. */
    public static boolean same(String read, String name) {
        List<String> words = words(read).stream().sorted().toList();
        return !words.isEmpty() && words.equals(words(name).stream().sorted().toList());
    }

    /** 0-1: jaka część słów z kartki jest w nazwie. */
    public static double score(String read, String name) {
        List<String> wanted = words(read);
        List<String> found = words(name);
        if (wanted.isEmpty() || found.isEmpty()) {
            return 0;
        }
        double sum = 0;
        int length = 0;
        for (String word : wanted) {
            sum += word.length() * found.stream().mapToDouble(other -> word(word, other)).max().orElse(0);
            length += word.length();
        }
        return Math.max(0, sum / length - EXTRA_WORD_COST * Math.max(0, found.size() - wanted.size()));
    }

    private static double word(String a, String b) {
        if (a.equals(b)) {
            return 1;
        }
        // Liczby (gramatura) muszą się zgadzać co do cyfry.
        if (Character.isDigit(a.charAt(0)) || Character.isDigit(b.charAt(0))) {
            return 0;
        }
        if (Math.min(a.length(), b.length()) >= 3 && (a.startsWith(b) || b.startsWith(a))) {
            return PREFIX;
        }
        double similarity = 1 - (double) distance(a, b) / Math.max(a.length(), b.length());
        return similarity >= MIN_WORD ? similarity * PREFIX : 0;
    }

    /** Odległość Levenshteina; też do numeru zamówienia, w którym model pomylił znak. */
    public static int distance(String a, String b) {
        int[] previous = new int[b.length() + 1];
        for (int j = 0; j <= b.length(); j++) {
            previous[j] = j;
        }
        for (int i = 1; i <= a.length(); i++) {
            int[] current = new int[b.length() + 1];
            current[0] = i;
            for (int j = 1; j <= b.length(); j++) {
                current[j] = Math.min(Math.min(current[j - 1], previous[j]) + 1,
                        previous[j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
            }
            previous = current;
        }
        return previous[b.length()];
    }
}
