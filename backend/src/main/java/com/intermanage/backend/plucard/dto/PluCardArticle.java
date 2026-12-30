package com.intermanage.backend.plucard.dto;

import java.time.Instant;

/**
 * Artykuł do okna „Zmień Kartę PLU” na karcie artykułu. Bieżących tekstów z Mercalys nie znamy, więc {@code composition},
 * {@code producer}, {@code storage} i {@code shelfLifeDays} to ostatnie wpisane z naszego programu (puste = żadne albo
 * wyczyszczone). {@code pluCode} pusty = artykuł nie ma kodu PLU i nie ma czego zmieniać. {@code order}: ostatnie
 * nieanulowane zlecenie PLU artykułu.
 */
public record PluCardArticle(String itm8, String name, String pluCode, String scaleEan, Sent composition, Sent producer,
        Sent storage, Sent shelfLifeDays, PluCodeResponse order) {

    /** Wartość wpisana w Mercalys przez nasze makro i kiedy je zlecono. */
    public record Sent(String value, Instant sentAt) {
    }
}
