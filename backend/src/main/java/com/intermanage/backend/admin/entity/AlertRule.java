package com.intermanage.backend.admin.entity;

import java.time.Duration;

/**
 * Reguły wykrywania nieprawidłowości. Nazwy stałych są w bazie, więc istniejących nie zmieniamy. Progi są tu, w jednym
 * miejscu, a opis pokazuje panel („Co sprawdzam”). {@code window}: okno zliczania i zarazem przerwa po oznaczeniu
 * alertu jako sprawdzony, żeby te same zdarzenia nie otworzyły go od razu znowu.
 */
public enum AlertRule {

    LOGIN_FAILURES_IP(AlertSeverity.HIGH, "Zgadywanie haseł z jednego adresu",
            "Co najmniej 10 nieudanych logowań z jednego adresu IP w 15 minut.", Duration.ofMinutes(15), 10),
    LOGIN_FAILURES_ACCOUNT(AlertSeverity.MEDIUM, "Ataki na jedno konto",
            "Co najmniej 5 nieudanych logowań na jeden login w 15 minut albo blokada loginu po serii błędów.",
            Duration.ofMinutes(15), 5),
    ADMIN_PANEL_ATTEMPT(AlertSeverity.HIGH, "Próba wejścia do panelu administratora",
            "Błędny kod z aplikacji, za dużo kodów albo dobre hasło do panelu z konta bez roli właściciela: ktoś zna "
                    + "hasło.", Duration.ofMinutes(15), 1),
    OWNER_NEW_ADDRESS(AlertSeverity.MEDIUM, "Właściciel z nowego adresu",
            "Udane logowanie konta właściciela (w sklepie albo w panelu) z adresu IP, z którego to konto jeszcze się "
                    + "nie logowało.", Duration.ofMinutes(15), 1),
    SERVER_ERRORS(AlertSeverity.HIGH, "Błędy serwera",
            "Co najmniej 10 odpowiedzi z błędem serwera (5xx) w 5 minut.", Duration.ofMinutes(5), 10),
    ACCESS_DENIED(AlertSeverity.MEDIUM, "Seria odmów dostępu",
            "Co najmniej 30 odmów (401, 403) dla jednego adresu IP w 10 minut: próby wejścia tam, gdzie nie wolno.",
            Duration.ofMinutes(10), 30),
    PATH_SCANNING(AlertSeverity.MEDIUM, "Skanowanie adresów",
            "Co najmniej 50 odpowiedzi „nie znaleziono” (404) dla jednego adresu IP w 5 minut.",
            Duration.ofMinutes(5), 50),
    RATE_LIMITED(AlertSeverity.LOW, "Limit zapytań",
            "Co najmniej 20 odpowiedzi „za dużo zapytań” (429) dla jednego adresu IP w 10 minut.",
            Duration.ofMinutes(10), 20),
    SLOW_REQUESTS(AlertSeverity.MEDIUM, "Wolne odpowiedzi",
            "Co najmniej 20 żądań dłuższych niż 5 sekund w 10 minut.", Duration.ofMinutes(10), 20),
    ERROR_LOGS(AlertSeverity.MEDIUM, "Błędy w logu backendu",
            "Co najmniej 10 wpisów ERROR w logu backendu w 5 minut.", Duration.ofMinutes(5), 10),
    JOB_FAILED(AlertSeverity.MEDIUM, "Zadanie w tle z błędem",
            "Ostatnie wykonanie zadania w tle skończyło się błędem.", Duration.ofMinutes(30), 1),
    JOB_STUCK(AlertSeverity.MEDIUM, "Zadanie w tle stoi",
            "Zadanie trwa dłużej niż godzinę albo jego termin minął o ponad 15 minut i nie ruszyło.",
            Duration.ofMinutes(30), 1),
    DISK_LOW(AlertSeverity.HIGH, "Mało miejsca na dysku",
            "Na dysku backendu zostało mniej niż 10% miejsca.", Duration.ofHours(1), 10),
    MEMORY_HIGH(AlertSeverity.MEDIUM, "Pełna pamięć backendu",
            "Sterta Javy zajęta w ponad 90% przez 5 kolejnych sprawdzeń (5 minut).", Duration.ofMinutes(30), 90),
    DB_POOL_EXHAUSTED(AlertSeverity.MEDIUM, "Brak wolnych połączeń z bazą",
            "Żądania czekają na połączenie z bazą przez 3 kolejne sprawdzenia (3 minuty).", Duration.ofMinutes(30),
            3),
    DB_LONG_QUERY(AlertSeverity.MEDIUM, "Bardzo długie zapytanie",
            "Zapytanie do bazy trwa dłużej niż 5 minut.", Duration.ofMinutes(30), 300),
    LOGS_DROPPED(AlertSeverity.LOW, "Utracone wpisy logów",
            "Część wpisów logów żądań i logowań przepadła (pełna kolejka albo baza nie przyjęła zapisu).",
            Duration.ofHours(1), 1);

    private final AlertSeverity severity;
    private final String label;
    private final String description;
    private final Duration window;
    private final int threshold;

    AlertRule(AlertSeverity severity, String label, String description, Duration window, int threshold) {
        this.severity = severity;
        this.label = label;
        this.description = description;
        this.window = window;
        this.threshold = threshold;
    }

    public AlertSeverity severity() {
        return severity;
    }

    public String label() {
        return label;
    }

    public String description() {
        return description;
    }

    public Duration window() {
        return window;
    }

    public int threshold() {
        return threshold;
    }
}
