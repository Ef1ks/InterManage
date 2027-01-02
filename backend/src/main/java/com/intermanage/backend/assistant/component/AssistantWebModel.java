package com.intermanage.backend.assistant.component;

import java.util.Map;

import tools.jackson.databind.JsonNode;

/** Model z dostępem do internetu (wyszukiwarka Google albo odczyt strony). Testy podstawiają własną odpowiedź. */
public interface AssistantWebModel {

    JsonNode generate(Map<String, Object> body);
}
