package com.intermanage.backend.portal.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Pobieranie stron WWW portalu przez agenta sklepu ({@code /api/store-agent/portal/**}, agent od 1.20.0). Serwer
 * decyduje, co pobrać, a agent tylko otwiera strony i pliki z portalu z sieci sklepu (portal wpuszcza konto sklepu
 * tylko z jego adresu IP) i odsyła je bez zmian.
 */
public final class PortalApi {

    private PortalApi() {
    }

    /** Krok: {@code PAGE} = strona do odesłania ({@code /page}), {@code FILE} = plik do odesłania ({@code /file}). */
    public record Step(String type, String url, String key) {

        public static Step page(String url) {
            return new Step("PAGE", url, null);
        }

        public static Step file(String url, String key) {
            return new Step("FILE", url, key);
        }
    }

    /**
     * Sprawdzenie portalu dla agenta: logowanie sklepu (hasło tylko w pamięci agenta na czas zadania) i pierwsze
     * kroki. Logowanie SOWA tylko przy sprawdzeniu, które go potrzebuje (agent od 1.21.0).
     */
    public record Task(UUID id, String kind, String login, String password, String sowaLogin, String sowaPassword,
            List<Step> steps) {
    }

    /** {@code task} puste = nic do zrobienia (agent nie jest głównym albo inne sprawdzenie trwa). */
    public record Next(Task task) {
    }

    /** Kolejne kroki po odczytaniu strony. */
    public record Steps(List<Step> steps) {
    }

    public record Finish(@NotNull Boolean ok, @Size(max = 4000) String message) {
    }
}
