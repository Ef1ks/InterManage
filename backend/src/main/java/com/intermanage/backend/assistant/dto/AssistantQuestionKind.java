package com.intermanage.backend.assistant.dto;

/** Rodzaj pytania nad polem tekstu; jedna wiadomość może mieć kilka rodzajów. */
public enum AssistantQuestionKind {
    CODES, ARTICLES, PLU, PROMOTIONS,
    /** Naprawa karty artykułu (jednostka, Przejście na kasy, VAT). */
    SALE_FIX,
    ARTICLE_DELETE,
    /** Przeniesienie stanu między artykułami. */
    TRANSFER,
    /** Szkic MM do uzupełnienia i utworzenia. */
    TRANSFER_NOTE,
    /** Protokół strat, potrzeb sklepu, reklamy, darowizny albo reprezentacji. */
    PROTOCOL,
    /** Cenówki z założonymi kodami PLU. */
    LABELS,
    CHOICE
}
