package com.intermanage.backend.dataentry.component;

import java.math.BigDecimal;
import java.util.List;

/**
 * Model językowy proponujący nowym artykułom nazwę, markę, podrodzinę i jednostkę. Produkcyjnie Gemini
 * ({@link GeminiSuggestionModel}), w testach podmieniany.
 */
public interface SuggestionModel {

    /** Nazwa modelu zapisywana przy propozycji. */
    String name();

    /** Czy model jest skonfigurowany (np. jest klucz API); bez niego propozycje idą tylko z kartoteki. */
    boolean available();

    /**
     * Odpowiedzi dla paczki pozycji z {@code prompt}, w dowolnej kolejności, z {@code id} pozycji.
     *
     * @throws Unavailable gdy model nie odpowiedział (limit, przeciążenie, błąd), także po ponowieniach
     */
    List<Answer> suggest(String systemInstruction, String prompt);

    /**
     * Krótsze nazwy dla pozycji z {@code prompt} ({@link SuggestionPrompt#shorten}), z {@code id} pozycji. Domyślnie
     * żadnych: nazwy zostają takie, jak były.
     *
     * @throws Unavailable gdy model nie odpowiedział
     */
    default List<Shortened> shorten(String prompt) {
        return List.of();
    }

    record Shortened(int id, String name) {
    }

    /**
     * Nazwa i marka pozycji z {@code prompt} (tego samego co w {@link #suggest}) od mocnego modelu. Domyślnie żadnych:
     * zostają nazwa i marka z {@link #suggest}.
     *
     * @throws Unavailable gdy model nie odpowiedział
     */
    default List<Naming> names(String prompt) {
        return List.of();
    }

    /** Model od nazw i marek zapisywany przy propozycji. */
    default String namingModel() {
        return name();
    }

    /** {@code brand}: {@code null}, gdy marki nie da się ustalić. */
    record Naming(int id, String name, String brand) {
    }

    record Answer(int id, String name, String brand, String subfamily, List<String> alternatives, Double confidence,
            String unit, BigDecimal netContent, Boolean deposit) {
    }

    class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }

        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
