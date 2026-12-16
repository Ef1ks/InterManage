package com.intermanage.backend.intake.service;

import java.text.Normalizer;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/** Nazwa sprzedawcy z dokumentu kontra nazwa z listy dostawców albo z KSeF, gdy nie ma NIP-u. */
final class SupplierNames {

    private SupplierNames() {
    }

    /**
     * Ta sama firma: te same litery albo te same słowa w innej kolejności („SPÓŁDZIELNIA MLECZARSKA MLEKOVITA” i
     * „MLEKOVITA SPOLDZIELNIA MLECZARSKA”), bez wielkości liter, polskich znaków, znaków i formy prawnej.
     */
    static boolean same(String a, String b) {
        List<String> wordsA = words(a);
        List<String> wordsB = words(b);
        String joined = String.join("", wordsA);
        if (joined.length() < 3) {
            return false;
        }
        return joined.equals(String.join("", wordsB))
                || wordsA.stream().sorted().toList().equals(wordsB.stream().sorted().toList());
    }

    private static List<String> words(String name) {
        if (name == null) {
            return List.of();
        }
        String plain = Normalizer.normalize(name.replace('ł', 'l').replace('Ł', 'L'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "").toLowerCase(Locale.ROOT);
        plain = plain.replaceAll("sp\\.?\\s*z\\s*o\\.?\\s*o\\.?|sp\\.?\\s*k\\.?|s\\.?\\s*a\\.?$|spolka.*", " ");
        return Arrays.stream(plain.split("[^a-z0-9]+")).filter(word -> !word.isEmpty()).toList();
    }
}
