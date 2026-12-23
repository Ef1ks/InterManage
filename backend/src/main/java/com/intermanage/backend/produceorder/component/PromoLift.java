package com.intermanage.backend.produceorder.component;

import java.time.LocalDate;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Ile razy więcej rodzaju schodzi w dniu promocji przy cenie znanej z góry z gazetki, formularza albo listy promocji:
 * towar o połowę tańszy sprzedaje się dwa razy lepiej. Reszta rodzaju sprzedaje się jak zwykle, więc promocja małego
 * artykułu prawie nie zmienia rodzaju. Jak ten sklep naprawdę reagował na promocje rodzaju, poprawia dopiero
 * {@link ProduceDemand}.
 *
 * <p>Sprawdzone 23.12.2026 na promocjach pięciu sklepów z 20.08-22.12.2026 (liczby w
 * {@code docs/moduly/zamowienie-warzyw.md}). Część klientów kupuje bez karty, ale cena uśredniona o tę część dawała większe
 * błędy niż sama cena z kartą.
 */
public final class PromoLift {

    /** Sama gazetka, bez niższej ceny. */
    private static final double SHOWN = 1.05;
    /**
     * Cena ponad tyle razy niższa od zwykłej to cena za inną jednostkę albo pomyłka w pliku, więc jej nie znamy. Najgłębsze
     * prawdziwe obniżki z 11-12.2026 to 5 razy (dynia z 4,99 na 0,99 zł, mandarynki z 14 na 2,99 zł).
     */
    private static final double MAX_CUT = 5.5;

    private PromoLift() {
    }

    /** Artykuł rodzaju: sprzedaż z ostatnich tygodni i zwykła cena, w jednostce rodzaju; cena 0 = nieznana. */
    public record Article(String itm8, double sold, double regularPrice) {
    }

    /**
     * Cena promocyjna artykułu w jednostce rodzaju. {@code regularPrice} z listy promocji, 0 = nieznana; {@code leaflet}:
     * z gazetki albo formularza, czyli z ceną z kartą, której lista promocji nie ma.
     */
    public record Offer(String itm8, LocalDate from, LocalDate to, double price, double regularPrice, boolean leaflet) {

        boolean covers(LocalDate day) {
            return !day.isBefore(from) && !day.isAfter(to);
        }
    }

    /**
     * @param national najniższa cena rodzaju z gazetek innych sklepów: gazetka jest krajowa, a sklep wgrywa swoją zwykle
     *                 dopiero przed startem albo wcale
     * @return mnożniki dni, w których jakaś cena jest znana
     */
    public static Map<LocalDate, Double> of(Collection<Article> articles, Collection<Offer> offers,
            Map<LocalDate, Double> national, List<LocalDate> days) {
        List<Article> selling = articles.stream().filter(article -> article.sold() > 0).toList();
        if (selling.isEmpty()) {
            return Map.of();
        }
        double sold = selling.stream().mapToDouble(Article::sold).sum();
        double priced = selling.stream().filter(article -> article.regularPrice() > 0).mapToDouble(Article::sold).sum();
        double kindPrice = priced > 0
                ? selling.stream().mapToDouble(article -> article.sold() * article.regularPrice()).sum() / priced
                : 0;
        Map<String, Article> byItm8 = articles.stream()
                .collect(Collectors.toMap(Article::itm8, Function.identity(), (first, second) -> first));
        Article main = selling.stream().max(Comparator.comparingDouble(Article::sold)).orElseThrow();
        Map<LocalDate, Double> result = new HashMap<>();
        for (LocalDate day : days) {
            Map<String, Offer> cheapest = offers.stream().filter(offer -> offer.covers(day) && offer.price() > 0)
                    .collect(Collectors.toMap(Offer::itm8, Function.identity(), PromoLift::cheaper));
            Double elsewhere = national.get(day);
            if (elsewhere != null && offers.stream().noneMatch(offer -> offer.leaflet() && offer.covers(day))) {
                String itm8 = cheapest.keySet().stream().map(byItm8::get).filter(article -> article != null)
                        .max(Comparator.comparingDouble(Article::sold)).orElse(main).itm8();
                cheapest.merge(itm8, new Offer(itm8, day, day, elsewhere, 0, true), PromoLift::cheaper);
            }
            moveToMain(cheapest, byItm8, main, main.regularPrice() > 0 ? main.regularPrice() : kindPrice, day);
            double lift = 0;
            double rest = 1;
            boolean known = false;
            for (Offer offer : cheapest.values()) {
                Article article = byItm8.get(offer.itm8());
                double share = article.sold() / sold;
                double usual = article.regularPrice() > 0 ? article.regularPrice()
                        : offer.regularPrice() > 0 ? offer.regularPrice() : kindPrice;
                double cut = usual / offer.price();
                if (cut > MAX_CUT) {
                    continue;
                }
                known = true;
                lift += share * SHOWN * Math.max(cut, 1);
                rest -= share;
            }
            if (known) {
                result.put(day, lift + Math.max(rest, 0));
            }
        }
        return result;
    }

    /**
     * Oferty artykułów, których sklep teraz nie sprzedaje, liczą się raz, jako cena najlepiej sprzedawanego. Formularz
     * wymienia osiem odmian jabłek, a sklep ma jedno „JABŁKO LUZ”; każda odmiana doliczana osobno dawała ×5 zamiast ×2.
     */
    private static void moveToMain(Map<String, Offer> cheapest, Map<String, Article> byItm8, Article main, double usual,
            LocalDate day) {
        List<Offer> unsold = cheapest.values().stream().filter(offer -> {
            Article article = byItm8.get(offer.itm8());
            return article == null || article.sold() <= 0;
        }).toList();
        unsold.forEach(offer -> cheapest.remove(offer.itm8()));
        unsold.stream().mapToDouble(Offer::price).filter(price -> usual / price <= MAX_CUT).min()
                .ifPresent(price -> cheapest.putIfAbsent(main.itm8(), new Offer(main.itm8(), day, day, price, 0, true)));
    }

    private static Offer cheaper(Offer a, Offer b) {
        double regular = Math.max(a.regularPrice(), b.regularPrice());
        Offer best = a.price() <= b.price() ? a : b;
        return new Offer(best.itm8(), best.from(), best.to(), best.price(), regular, a.leaflet() || b.leaflet());
    }
}
