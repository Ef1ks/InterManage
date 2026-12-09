package com.intermanage.backend.supplier.component;

import java.text.Normalizer;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Słowa wyróżniające nazwę dostawcy do wykrywania tej samej firmy pod nowym NIP-em: wielkie litery bez polskich znaków,
 * bez form prawnych i ogólnych słów („sp. z o.o.”, „PPHU”, „spółdzielnia mleczarska”, „przedsiębiorstwo handlowe”),
 * słowa od 3 liter. Sprawdzone na listach dostawców pięciu sklepów (12.2026).
 */
public final class SupplierNameWords {

    private static final Set<String> COMMON = Set.of(
            "SP", "Z", "O", "OO", "SPOLKA", "ZOO", "SPZOO", "SA", "S", "A", "SJ", "J", "SC", "C", "SK", "K",
            "KOMANDYTOWA", "JAWNA", "AKCYJNA", "CYWILNA", "OGRANICZONA", "OGRANICZON", "OGRANICZO",
            "ODPOWIEDZIALNOSCIA", "ODPOWIEDZIALNOSCI", "SPOLDZIELNIA", "OKREGOWA", "MLECZARSKA", "W", "I", "ORAZ",
            "DLA", "NA", "PHU", "FHU", "PPHU", "PHUP", "PPH", "PH", "PW", "PPUH", "PUH", "FPHU", "ZPHU", "PTHU", "FH",
            "FPH", "PU", "UH", "HU", "PRZEDSIEBIORSTWO", "PRODUKCYJNO", "HANDLOWO", "USLUGOWE", "HANDLOWE",
            "PRODUKCYJNE", "USLUGOWO", "FIRMA", "ZAKLAD", "ZAKLADY", "ZAKLADU", "GROUP", "GRUPA", "POLSKA", "POLAND",
            "PL", "CO", "LTD", "GMBH");

    /** Słowo w nazwach większej liczby dostawców sklepu jest ogólne (np. TRADE, DISTRIBUTION). */
    static final int MAX_WORD_SUPPLIERS = 2;

    private SupplierNameWords() {
    }

    public static Set<String> of(String name) {
        String plain = Normalizer.normalize(name == null ? "" : name.toUpperCase(Locale.ROOT).replace('Ł', 'L'),
                Normalizer.Form.NFD).replaceAll("\\p{M}", "").replaceAll("[^A-Z0-9]+", " ").strip();
        Set<String> words = new LinkedHashSet<>();
        for (String word : plain.split(" ")) {
            if (word.length() >= 3 && !COMMON.contains(word) && !word.chars().allMatch(Character::isDigit)) {
                words.add(word);
            }
        }
        return words;
    }

    /** W ilu nazwach występuje każde słowo. */
    public static Map<String, Integer> frequency(Collection<Set<String>> names) {
        Map<String, Integer> counts = new HashMap<>();
        names.forEach(words -> words.forEach(word -> counts.merge(word, 1, Integer::sum)));
        return counts;
    }

    /**
     * Wspólne rzadkie słowa dwóch nazw, gdy nazwy są podobne: co najmniej jedno ma 4 litery i wspólne słowa to połowa
     * wszystkich rzadkich albo całe słowa krótszej nazwy; inaczej pusty zbiór.
     */
    public static Set<String> similar(Set<String> a, Set<String> b, Map<String, Integer> frequency) {
        Set<String> rareA = rare(a, frequency);
        Set<String> rareB = rare(b, frequency);
        Set<String> common = new LinkedHashSet<>(rareA);
        common.retainAll(rareB);
        if (common.stream().noneMatch(word -> word.length() >= 4)) {
            return Set.of();
        }
        Set<String> all = new LinkedHashSet<>(rareA);
        all.addAll(rareB);
        boolean half = common.size() * 2 >= all.size();
        boolean shorter = common.size() == Math.min(rareA.size(), rareB.size());
        return half || shorter ? common : Set.of();
    }

    private static Set<String> rare(Set<String> words, Map<String, Integer> frequency) {
        Set<String> rare = new LinkedHashSet<>();
        words.stream().filter(word -> frequency.getOrDefault(word, 0) <= MAX_WORD_SUPPLIERS).forEach(rare::add);
        return rare;
    }
}
