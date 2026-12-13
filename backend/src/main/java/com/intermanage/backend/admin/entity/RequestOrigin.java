package com.intermanage.backend.admin.entity;

/** Kto wywołał żądanie w logach panelu. Nazwy stałych są w bazie; brak wartości = program nie podał (np. starszy). */
public enum RequestOrigin {
    /** Osoba: kliknięcie, klawisz, otwarcie strony albo powrót do karty chwilę przed żądaniem. */
    USER,
    /** Automat: odświeżanie w tle, liczniki w menu, programy w sklepie. */
    AUTO;

    /** Wartość nagłówka {@code X-Request-Origin} ({@code user} / {@code auto}); inna albo brak = {@code null}. */
    public static RequestOrigin fromHeader(String value) {
        if (value == null) {
            return null;
        }
        return switch (value.trim().toLowerCase(java.util.Locale.ROOT)) {
            case "user" -> USER;
            case "auto" -> AUTO;
            default -> null;
        };
    }
}
