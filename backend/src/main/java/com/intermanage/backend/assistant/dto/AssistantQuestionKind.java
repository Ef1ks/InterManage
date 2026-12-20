package com.intermanage.backend.assistant.dto;

/** Rodzaj pytania nad polem tekstu; jedna wiadomość może mieć kilka rodzajów. */
public enum AssistantQuestionKind {
    CODES, ARTICLES, PLU, PROMOTIONS,
    /** Naprawa karty artykułu (jednostka, Przejście na kasy, VAT). */
    SALE_FIX,
    /** Przeniesienie stanu między artykułami. */
    TRANSFER,
    /** Cenówki z założonymi kodami PLU. */
    LABELS,
    CHOICE
}
