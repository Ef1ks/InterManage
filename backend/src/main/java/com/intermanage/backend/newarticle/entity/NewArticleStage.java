package com.intermanage.backend.newarticle.entity;

/** Etap zakładania kartoteki (nazwy trafiają do bazy). */
public enum NewArticleStage {
    /** Plik nowych artykułów czeka na zapis i wczytanie do programu sklepu. */
    ARTICLE,
    /** Artykuł jest w programie sklepu, makro ustawia na karcie kaucję albo kod PLU. */
    CARD,
    /** Karta gotowa, makro drukuje oczekujące etykiety i wysyła ceny na kasy. */
    PRICES,
    DONE
}
