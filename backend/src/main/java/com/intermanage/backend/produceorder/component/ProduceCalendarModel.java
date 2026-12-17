package com.intermanage.backend.produceorder.component;

import java.util.List;

import com.intermanage.backend.produceorder.entity.ProduceCategory;

/** Model AI, który z nazw artykułów całej gamy układa rodzaje warzyw i owoców i opisuje ich sezon. */
public interface ProduceCalendarModel {

    /** Opis rodzaju: popyt 12 miesięcy (0-100), pochodzenie (12 znaków P, I, -), trwałość w sklepie. */
    record Season(ProduceCategory category, boolean core, List<Integer> monthDemand, String monthOrigins,
            int shelfLifeDays, String note) {
    }

    /** Rodzaj do opisania i wartość jego sprzedaży od stycznia do grudnia wobec najlepszego miesiąca (100) albo null. */
    record KindSales(String name, List<Integer> monthSales) {
    }

    boolean available();

    /** Rodzaje całej gamy: z nazw artykułów i te, których sklepy nie mają, a supermarket może sprzedawać. */
    List<String> kinds(List<String> articleNames);

    /**
     * Rodzaj każdego artykułu w tej samej kolejności: nazwa z {@code kinds} albo nowa, pusty tekst = to nie warzywo ani
     * owoc, {@code null} = model pominął artykuł.
     */
    List<String> assign(List<String> articleNames, List<String> kinds);

    /** Opis rodzajów w tej samej kolejności; {@code null} = model pominął rodzaj albo podał niepełne dane. */
    List<Season> seasons(List<KindSales> kinds);
}
