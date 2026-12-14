package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.intermanage.backend.dataentry.component.Measure;

/**
 * Towar na wagę z lady tradycyjnej (ustalenie z 11.12.2026): wędliny (rejon 33, Wędliny Trad) i sery (32, Nabiał
 * Trad) przychodzą zwykle z ilością z ułamkiem (kg z wagi), a w sklepie mają kod 24, jednostkę kg i PLU. Ilość
 * z ułamkiem sama nie wystarcza (warzywa, mięso z lady też ją mają), więc rejon wskazuje dopiero nazwa pozycji.
 */
public final class WeighedGoods {

    public static final String COLD_CUTS = "33";
    public static final String CHEESE = "32";

    // Początki słów z nazw z faktur (bez polskich liter, wielkie litery).
    private static final Pattern COLD_CUT_WORDS = Pattern.compile("\\b(SZYNK|KIELB|KIELBAS|POLEDW|BOCZ|SALAMI|"
            + "KABAN|BALERON|SCHAB|PASZTET|KASZANK|SALCESON|MORTADEL|KARKOW|LOPATK|GOLONK|PEPPERON|CHORIZO|"
            + "KRAKOWSK|MYSLIWSK|ZYWIECK|PRASOWAN|PIECZEN|ROLAD|WEDZONK|SERDELOW|LEBERK|PARMENS|PROSCIUT|"
            + "SOPOCK|BIALA DELIKATES|WEDLIN|KURCZAK GOTOWAN|PIERS GOT|INDYK GOTOWAN)");
    private static final Pattern CHEESE_WORDS = Pattern.compile("\\b(SER\\b|SERY\\b|GOUDA|EDAM|EDAMSK|MOZZAR|BRIE|"
            + "CAMEMB|TWAROG|BRYNDZ|OSCYP|GORGONZ|PARMEZ|GRANA PADANO|CHEDDAR|EMENTAL|EMMENT|TYLZYCK|RADAMER|"
            + "MASDAM|BUNDZ|FETA|HALLOUMI|GRUYER|LEERDAM|MAASDAM|HOLENDERSK|KORYCINSK|SCAMORZ)");
    private static final Pattern CHEESE_EXCEPTIONS = Pattern.compile("\\b(SEROWY|SEROWA|SEROWE|SERNIK|DESER)");

    private WeighedGoods() {
    }

    /** Ilość z ułamkiem (np. 3,456 kg z wagi); całe sztuki i brak ilości to {@code false}. */
    public static boolean fractional(BigDecimal quantity) {
        return quantity != null && quantity.signum() > 0 && quantity.stripTrailingZeros().scale() > 0;
    }

    /**
     * Rejon lady tradycyjnej po nazwie pozycji: {@value #COLD_CUTS} wędliny, {@value #CHEESE} sery, inaczej
     * {@code null}. Wędlina wygrywa przy obu („SZYNKA Z SEREM”).
     */
    public static String region(String name) {
        if (name == null || name.isBlank()) {
            return null;
        }
        String text = plain(name);
        if (COLD_CUT_WORDS.matcher(text).find()) {
            return COLD_CUTS;
        }
        String withoutExceptions = CHEESE_EXCEPTIONS.matcher(text).replaceAll(" ");
        return CHEESE_WORDS.matcher(withoutExceptions).find() ? CHEESE : null;
    }

    /**
     * Uwaga dla pozycji uznanej za towar na wagę, której nazwa podaje wagę poniżej 1 kg („SZYNKA 150G”, „OK.0,6KG”):
     * może to wędlina albo ser w kawałku sprzedawany na sztuki, a nie z lady; inaczej {@code null}.
     */
    public static String pieceWarning(String name, String region) {
        Measure measure = Measure.parse(name);
        if (measure == null || !Measure.KG.equals(measure.unit()) || measure.netContent() == null
                || measure.netContent().signum() <= 0 || measure.netContent().compareTo(BigDecimal.ONE) >= 0) {
            return null;
        }
        String grams = measure.netContent().movePointRight(3).stripTrailingZeros().toPlainString();
        return "Nazwa podaje wagę " + grams + " g: może to " + (CHEESE.equals(region) ? "ser" : "wędlina")
                + " w kawałku na sztuki, a nie z lady. Sprawdź, czy kod 24 i jednostka kg są dobre";
    }

    /**
     * Nazwa z kartoteki zawarta w nazwie z faktury: każde jej słowo (bez jednoliterowych) jest słowem nazwy z faktury,
     * a słów jest co najmniej dwa („SALCESON WLOSKI” w „PP.KS.SALCESON WŁOSKI POLSKIE PRZYSMAKI STANDARD”).
     */
    public static boolean nameContains(String invoiceName, String catalogName) {
        if (invoiceName == null || catalogName == null) {
            return false;
        }
        Set<String> invoiceWords = new HashSet<>(Arrays.asList(plain(invoiceName).strip().split(" ")));
        List<String> catalogWords = Arrays.stream(plain(catalogName).strip().split(" "))
                .filter(word -> word.length() > 1).toList();
        return catalogWords.size() >= 2 && invoiceWords.containsAll(catalogWords);
    }

    private static String plain(String text) {
        return Normalizer.normalize(text.toUpperCase(Locale.ROOT), Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replace('Ł', 'L').replaceAll("[^A-Z0-9]+", " ");
    }
}
