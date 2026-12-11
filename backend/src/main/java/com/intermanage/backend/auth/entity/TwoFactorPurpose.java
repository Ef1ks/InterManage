package com.intermanage.backend.auth.entity;

/** Do czego służy kod drugiego kroku. Nazwa stałej trafia do bazy, więc istniejących nie zmieniamy. */
public enum TwoFactorPurpose {
    /** Logowanie w przeglądarce. */
    LOGIN,
    /** Dodanie kolejnego konta przy przełączaniu kont. */
    ADD_ACCOUNT,
    /** Logowanie w aplikacji mobilnej (token w treści odpowiedzi). */
    MOBILE,
    /** Potwierdzenie adresu przy włączaniu kodów na e-mail (Moje konto). */
    SETUP_EMAIL
}
