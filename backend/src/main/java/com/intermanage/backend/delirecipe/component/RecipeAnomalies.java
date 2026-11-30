package com.intermanage.backend.delirecipe.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.Locale;

/**
 * Nietypowe ilości w składzie wyrobu, do sprawdzenia: składnik większy niż 1,5 × cała partia gotowego produktu
 * (np. PEKLOSOL 220 kg na 100 kg) albo dodatek (nie mięso i nie podroby) ponad 20% partii (np. przyprawa 62,6 kg na
 * 100 kg). Mięso bywa większe od partii (ubytek przy wędzeniu i pieczeniu, 100 kg mięsa na 71,2 kg), stąd 1,5.
 * Na pliku E-haccp sklepu z 07.2026 reguła wskazała tylko te dwa błędy (61 pozycji). Ta sama reguła jest we froncie
 * ({@code features/deli-recipes/format.ts}, {@code anomalyOf}), zmiana = zmiana w obu.
 */
public final class RecipeAnomalies {

    private static final BigDecimal WHOLE_BATCH = new BigDecimal("1.5");
    private static final BigDecimal ADDITIVE_SHARE = new BigDecimal("0.2");
    private static final BigDecimal THOUSAND = BigDecimal.valueOf(1000);

    private RecipeAnomalies() {
    }

    /** Opis nietypowej ilości albo {@code null}; bez ilości partii i przy sztukach nic nie sprawdzamy. */
    public static String of(String nameKey, BigDecimal quantity, String unit, BigDecimal batchYield) {
        if (quantity == null || batchYield == null || batchYield.signum() <= 0) {
            return null;
        }
        BigDecimal kg = switch (unit) {
            case "kg", "l" -> quantity;
            case "g", "ml" -> quantity.divide(THOUSAND, 6, RoundingMode.HALF_UP);
            default -> null;
        };
        if (kg == null) {
            return null;
        }
        if (kg.compareTo(batchYield.multiply(WHOLE_BATCH)) > 0) {
            return "Więcej niż cała partia: " + format(kg) + " kg na " + format(batchYield) + " kg gotowego";
        }
        if (!isRawMeat(nameKey) && kg.compareTo(batchYield.multiply(ADDITIVE_SHARE)) > 0) {
            return "Dodatek to ponad 20% partii: " + format(kg) + " kg na " + format(batchYield) + " kg gotowego";
        }
        return null;
    }

    /** Surowiec mięsny (mięso, podroby), a nie przyprawa ani dodatek; klucz nazwy jak {@code DataEntryLinkService.code}. */
    public static boolean isRawMeat(String nameKey) {
        return nameKey.startsWith("MIESO") || nameKey.startsWith("PODROBY");
    }

    private static String format(BigDecimal value) {
        DecimalFormat format = new DecimalFormat("#,##0.###", DecimalFormatSymbols.getInstance(Locale.forLanguageTag("pl")));
        return format.format(value);
    }
}
