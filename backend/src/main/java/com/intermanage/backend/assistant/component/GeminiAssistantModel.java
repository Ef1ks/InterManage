package com.intermanage.backend.assistant.component;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/** Asystent na Gemini ({@code app.ai.assistant.model}), zużycie tokenów jako {@link AiFeature#ASSISTANT}. */
@Component
public class GeminiAssistantModel implements AssistantModel {

    private final GeminiJsonClient gemini;
    private final String model;

    public GeminiAssistantModel(GeminiJsonClient gemini, @Value("${app.ai.assistant.model}") String model) {
        this.gemini = gemini;
        this.model = model;
    }

    @Override
    public boolean configured() {
        return gemini.configured();
    }

    @Override
    public JsonNode generate(Map<String, Object> body) {
        return gemini.generateRaw(model, AiFeature.ASSISTANT, body);
    }
}
