package com.intermanage.backend.sales.dto;

import java.util.List;
import java.util.UUID;

/** Okno łączenia artykułu: sam artykuł i każdy inny sklep raportu z jego odpowiednikiem albo kandydatami. */
public record ArticleLinkOptions(Store store, Item item, List<Target> targets) {

    public record Store(UUID id, String number, String name) {
    }

    /** {@code nomenclature}: podrodzina z kartoteki sklepu, {@code hint}: jej nazwa. */
    public record Item(String itm8, String name, String brand, String nomenclature, String hint) {
    }

    /**
     * {@code linked} z {@code linkId}: połączony ręcznie (id do odłączenia). {@code same}: bez połączenia, ale sklep
     * sprzedał ten sam krajowy ITM8, więc raporty i tak go łączą. Bez obu {@code candidates} to artykuły sprzedane w
     * okresie, które można połączyć.
     */
    public record Target(Store store, Item linked, UUID linkId, Item same, List<Item> candidates) {
    }
}
