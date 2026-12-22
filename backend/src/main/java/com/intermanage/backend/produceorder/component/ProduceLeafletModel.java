package com.intermanage.backend.produceorder.component;

import java.math.BigDecimal;
import java.util.List;

/** Model AI czytający PDF formularza IMC i łączący jego artykuły z naszymi po nazwie. W testach podstawiony. */
public interface ProduceLeafletModel {

    /**
     * Artykuł z formularza: przyszły kod centrali, nazwa, opakowanie, ceny (z kartą tylko, gdy formularz ją podaje), kod
     * do sprzedaży i nazwa rodzaju z listy ({@code null} = żaden nie pasuje). {@code correctedBasePrice}: cena bazowa po
     * zapowiedzianej korekcie, {@code note}: uwaga formularza do artykułu (obie tylko, gdy formularz je podaje).
     */
    record Item(String code, String name, String pack, BigDecimal basePrice, BigDecimal correctedBasePrice,
            BigDecimal salePrice, BigDecimal cardPrice, String shelfCode, String note, String kind) {
    }

    /** Artykuł z formularza i nazwy naszych artykułów z tego samego rodzaju. */
    record Match(String name, List<String> articleNames) {
    }

    boolean available();

    List<Item> read(String title, String text, List<String> kinds);

    /** Dla każdego artykułu nazwy z jego listy, które są tym samym towarem (puste = nowy towar). */
    List<List<String>> match(List<Match> items);
}
