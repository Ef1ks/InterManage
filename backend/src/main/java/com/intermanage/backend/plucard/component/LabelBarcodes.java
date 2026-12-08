package com.intermanage.backend.plucard.component;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Kody kreskowe z etykiety (odczytane przez AI albo wpisane w wyszukiwarkę) zamienione na klucze kartoteki. Kod wagowy
 * (EAN-13 zaczynający się od 2, np. {@code 2421880012345}) niesie w środku wagę albo cenę, więc z kartoteką
 * ({@code 2421880000000}) porównujemy tylko pierwsze {@value #PREFIX} cyfry; pozostałe kody (EAN-8, EAN-13, GTIN-14
 * z zerem z przodu) dokładnie.
 */
public final class LabelBarcodes {

    public static final int PREFIX = 7;

    private LabelBarcodes() {
    }

    /** Klucze do szukania: pełne kody i prefiksy kodów wagowych. */
    public record Keys(Set<String> eans, Set<String> prefixes) {

        public boolean isEmpty() {
            return eans.isEmpty() && prefixes.isEmpty();
        }

        /** Czy EAN z kartoteki pasuje do któregoś kodu. */
        public boolean matches(String ean) {
            if (ean == null) {
                return false;
            }
            return eans.contains(ean)
                    || ean.length() == 13 && prefixes.contains(ean.substring(0, PREFIX));
        }
    }

    /** Kody z etykiety: tylko cyfry, długość EAN-8/UPC/EAN-13/GTIN-14 i poprawna cyfra kontrolna (AI myli cyfry). */
    public static List<String> valid(List<String> raw) {
        Set<String> codes = new LinkedHashSet<>();
        for (String value : raw == null ? List.<String>of() : raw) {
            String code = digits(value);
            if (code.length() == 14 && code.startsWith("0")) {
                code = code.substring(1);
            }
            if (code.length() == 12) {
                code = "0" + code;
            }
            if ((code.length() == 8 || code.length() == 13) && checkDigitOk(code)) {
                codes.add(code);
            }
        }
        return new ArrayList<>(codes);
    }

    /** Klucze dla kodów (już oczyszczonych albo wpisanych ręcznie, bez sprawdzania cyfry kontrolnej). */
    public static Keys keys(List<String> codes) {
        Set<String> eans = new LinkedHashSet<>();
        Set<String> prefixes = new LinkedHashSet<>();
        for (String value : codes) {
            String code = digits(value);
            if (code.length() < 8) {
                continue;
            }
            if (code.length() == 13 && code.startsWith("2")) {
                prefixes.add(code.substring(0, PREFIX));
            } else {
                eans.add(code);
                if (code.length() < 13) {
                    eans.add("0".repeat(13 - code.length()) + code);
                }
                if (code.length() == 14 && code.startsWith("0")) {
                    eans.add(code.substring(1));
                }
            }
        }
        return new Keys(eans, prefixes);
    }

    static boolean checkDigitOk(String code) {
        int sum = 0;
        int weight = 3;
        for (int i = code.length() - 2; i >= 0; i--) {
            sum += (code.charAt(i) - '0') * weight;
            weight = weight == 3 ? 1 : 3;
        }
        return (10 - sum % 10) % 10 == code.charAt(code.length() - 1) - '0';
    }

    private static String digits(String value) {
        return value == null ? "" : value.replaceAll("[^0-9]", "");
    }
}
