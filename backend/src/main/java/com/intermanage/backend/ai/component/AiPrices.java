package com.intermanage.backend.ai.component;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;

/**
 * Cennik Gemini w dolarach za milion tokenów (plan płatny, tryb standardowy, stan z 2026-12-15:
 * aistudio.google.com/docs/pricing). Myślenie modelu kosztuje jak odpowiedź. Nowy model albo zmiana ceny = nowy wiersz
 * z datą, od której obowiązuje. To szacunek: rachunek Google może się różnić (np. od 2027-01-12 zapis do pamięci
 * podręcznej w Gemini 4 kosztuje 1,25 ceny wejścia, a odpowiedź modelu nie mówi, ile tokenów zapisano).
 */
public final class AiPrices {

    private record Price(String model, LocalDate from, BigDecimal input, BigDecimal cached, BigDecimal output) {

        Price(String model, String from, String input, String cached, String output) {
            this(model, LocalDate.parse(from), new BigDecimal(input), new BigDecimal(cached), new BigDecimal(output));
        }
    }

    private static final List<Price> PRICES = List.of(
            new Price("gemini-3.5-flash-lite", "2026-01-01", "0.30", "0.03", "2.50"),
            new Price("gemini-3.6-flash", "2026-01-01", "0.75", "0.075", "3.75"),
            new Price("gemini-3.6-flash", "2027-01-01", "1.50", "0.15", "7.50"),
            new Price("gemini-3.8-flash", "2026-01-01", "0.75", "0.075", "3.75"),
            new Price("gemini-3.8-flash", "2027-01-01", "1.50", "0.15", "7.50"),
            new Price("gemini-4-hydrogen", "2026-01-01", "1.50", "0.075", "7.50"));

    private AiPrices() {
    }

    /** Dni, od których zmienia się któraś cena: okres raportu trzeba w nich podzielić. */
    public static List<LocalDate> changes() {
        return PRICES.stream().map(Price::from).distinct().sorted().toList();
    }

    /** Koszt w dolarach tokenów zużytych w dniu {@code day}; {@code null}, gdy modelu nie ma w cenniku. */
    public static BigDecimal cost(String model, LocalDate day, long promptTokens, long cachedTokens,
            long outputTokens) {
        return PRICES.stream().filter(price -> price.model().equals(model) && !price.from().isAfter(day))
                .max(Comparator.comparing(Price::from))
                .map(price -> price.input().multiply(BigDecimal.valueOf(promptTokens - cachedTokens))
                        .add(price.cached().multiply(BigDecimal.valueOf(cachedTokens)))
                        .add(price.output().multiply(BigDecimal.valueOf(outputTokens))).movePointLeft(6))
                .orElse(null);
    }
}
