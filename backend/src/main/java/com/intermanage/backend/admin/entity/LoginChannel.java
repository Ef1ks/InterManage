package com.intermanage.backend.admin.entity;

/** Skąd przyszła próba logowania. Nazwy stałych są w bazie. */
public enum LoginChannel {
    /** Przeglądarka, aplikacja sklepu. */
    WEB,
    /** Aplikacja mobilna. */
    MOBILE,
    /** Dodanie konta przy przełączaniu kont. */
    SWITCH,
    /** Hasło do panelu administratora. */
    ADMIN,
    /** Kod z aplikacji uwierzytelniającej w panelu administratora. */
    ADMIN_CODE,
    /** Inna ścieżka (na przyszłość). */
    OTHER
}
