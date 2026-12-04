package com.intermanage.backend.common.component;

/**
 * EAN, po którym raporty porównujące sklepy łączą ten sam towar. Kody wagi i sklepu (EAN od 2 z 12-13 cyframi), krótkie
 * kody i kody nie z cyfr są w każdym sklepie inne, więc nie łączą sklepów: taki towar łączy się ręcznie (połączenia
 * artykułów sklepów).
 */
public final class PairEan {

    private PairEan() {
    }

    /** EAN bez zer wiodących albo {@code null}, gdy kod nie nadaje się do łączenia sklepów. */
    public static String of(String ean) {
        if (ean == null) {
            return null;
        }
        String code = ean.strip().replaceFirst("^0+", "");
        if (code.length() < 8 || !code.chars().allMatch(Character::isDigit)
                || code.length() >= 12 && code.charAt(0) == '2') {
            return null;
        }
        return code;
    }
}
