package com.intermanage.backend.common.component;

/**
 * Kody wagi (EAN-13 od 2, w środku waga albo cena). Kody producenta (21-23, 25-29, np. twaróg OSM Śrem
 * {@code 2962525006449} = towar 2962525, 0,644 kg) Mercalys trzyma jako wzór: 7 cyfr i zera ({@code 2962525000000},
 * cyfra kontrolna też 0), a kasa czyta po nich każdą paczkę. Kody 24 nadaje sklep (wolne kody 240001-242999), a kody
 * 20 to kody wewnętrzne bez wzoru (na produkcji 18.12.2026 prawie żaden nie ma zer na końcu).
 */
public final class ScaleCode {

    public static final int LENGTH = 13;
    /** Cyfry wzoru: 2, cyfra rodzaju i 5 cyfr towaru. */
    public static final int TEMPLATE_DIGITS = 7;
    /**
     * Wspólny początek kodów jednego towaru producenta: ostatnia cyfra wzoru bywa różna dla tego samego towaru
     * (twaróg półtłusty krajanka OSM Śrem ma 2962520, 2962522, 2962523, 2962526 i 2962528).
     */
    public static final int FAMILY_DIGITS = 6;
    private static final String ZEROS = "0".repeat(LENGTH - TEMPLATE_DIGITS);

    private ScaleCode() {
    }

    /** Cyfry kodu bez zer wiodących (GTIN-14 z zerem z przodu = EAN-13); nie same cyfry = {@code null}. */
    private static String digits(String raw) {
        if (raw == null) {
            return null;
        }
        String code = raw.strip().replaceFirst("^0+", "");
        return code.chars().allMatch(Character::isDigit) ? code : null;
    }

    /** Wzór kodu wagi producenta (7 cyfr i zera) albo {@code null}, gdy to nie kod wagi producenta. */
    public static String producerTemplate(String raw) {
        String code = digits(raw);
        if (code == null || code.length() != LENGTH || code.charAt(0) != '2') {
            return null;
        }
        char kind = code.charAt(1);
        if (kind == '0' || kind == '4') {
            return null;
        }
        return code.substring(0, TEMPLATE_DIGITS) + ZEROS;
    }

    /** Czy kod to już sam wzór kodu wagi producenta (zera w miejscu wagi i cyfry kontrolnej). */
    public static boolean isProducerTemplate(String raw) {
        String code = digits(raw);
        return code != null && code.equals(producerTemplate(code));
    }

    /** Kod wagi sklepu: 24 i 11 cyfr. */
    public static boolean isStoreCode(String raw) {
        String code = digits(raw);
        return code != null && code.length() == LENGTH && code.startsWith("24");
    }

    /** Początek wspólny dla kodów jednego towaru producenta ({@value #FAMILY_DIGITS} cyfr). */
    public static String family(String template) {
        return template.substring(0, FAMILY_DIGITS);
    }
}
