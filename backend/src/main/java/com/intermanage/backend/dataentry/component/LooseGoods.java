package com.intermanage.backend.dataentry.component;

import java.math.BigDecimal;
import java.util.Arrays;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Towar na luz (ustalenie z 16.12.2026, cukierki Roshen): klient kupuje go na wagę, więc nazwa nowego artykułu nie ma
 * gramatury („FLAKSI COCOA LUZ”, nie „FLAKSI COCOA LUZ 500G”). Ta sama reguła we froncie: {@code lib/loose-goods.ts}.
 */
public final class LooseGoods {

    /** LUZ albo LUZEM jako całe słowo; cyfra obok może być („LUZ10KG”), LUZAK i PRZEDLUZACZ to nie luz. */
    private static final Pattern WORD = Pattern.compile("(?<![A-Z])LUZ(?:EM)?(?![A-Z])");

    /**
     * Nomenklatury lad i stoisk na wagę: mięso i drób z lady, sery i wędliny tradycyjne, ryby i owoce morza, słodycze
     * i ciasta na wagę, dania gotowe. Są w nich też opakowania na sztuki (lizak 30 g, babka 350 g), więc sam kod nie
     * wystarcza.
     */
    private static final Set<String> FAMILIES = Set.of("24", "32", "33", "36", "46", "1572", "1573", "1574", "1575",
            "1576", "1940", "3401", "3501", "3502");
    private static final Set<String> KG_UNITS = Set.of("kg", "kgm", "kilogram");

    private LooseGoods() {
    }

    /**
     * Czy artykuł sprzedaje się na luz: „luz” w którejś nazwie (poza towarem na litry, „PIWO LUZ 0,5L” to butelka) albo
     * nomenklatura na wagę i faktura w kg lub opakowanie od 1 kg (worek cukierków).
     */
    public static boolean matches(String subfamily, String invoiceUnit, String... names) {
        Measure measure = Arrays.stream(names).map(Measure::parse).filter(Objects::nonNull).findFirst().orElse(null);
        if (measure != null && Measure.L.equals(measure.unit())) {
            return false;
        }
        if (Arrays.stream(names).filter(Objects::nonNull).anyMatch(name -> WORD.matcher(Measure.plain(name)).find())) {
            return true;
        }
        if (subfamily == null || FAMILIES.stream().noneMatch(subfamily::startsWith)) {
            return false;
        }
        return invoicedPerKg(invoiceUnit) || measure != null && measure.packCount() == 1
                && measure.netContent().compareTo(BigDecimal.ONE) >= 0;
    }

    /** Pozycja faktury w kilogramach: cena jest za kg, więc towar na luz ma kg i wagę 1. */
    public static boolean invoicedPerKg(String invoiceUnit) {
        return invoiceUnit != null
                && KG_UNITS.contains(invoiceUnit.strip().toLowerCase(Locale.ROOT).replaceAll("\\.$", ""));
    }

    /** Nazwa bez gramatury; sama gramatura zostaje, żeby nazwa nie była pusta. */
    public static String withoutMeasure(String name) {
        if (name == null) {
            return null;
        }
        String text = Measure.normalizeName(name, null);
        return text.isEmpty() ? name : text;
    }
}
