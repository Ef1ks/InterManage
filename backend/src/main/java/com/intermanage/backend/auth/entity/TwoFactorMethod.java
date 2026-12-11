package com.intermanage.backend.auth.entity;

/** Drugi krok logowania. Nazwa stałej trafia do bazy, więc istniejących nie zmieniamy. */
public enum TwoFactorMethod {
    /** Kod z aplikacji uwierzytelniającej (Google Authenticator, Microsoft Authenticator…). */
    TOTP,
    /** Kod wysyłany mailem przy każdym logowaniu. */
    EMAIL
}
