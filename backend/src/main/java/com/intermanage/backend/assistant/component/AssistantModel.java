package com.intermanage.backend.assistant.component;

import java.util.Map;

import tools.jackson.databind.JsonNode;

/**
 * Model językowy asystenta: jedno zapytanie {@code generateContent} (rozmowa, instrukcja i opis narzędzi), w odpowiedzi
 * cała odpowiedź modelu z częściami (tekst albo wywołania funkcji). Testy podstawiają własną odpowiedź.
 */
public interface AssistantModel {

    boolean configured();

    JsonNode generate(Map<String, Object> body);
}
