package com.intermanage.backend.assistant.component;

import java.util.Map;

import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

/** Asystent na Gemini ({@link GeminiJsonClient}), zużycie tokenów jako {@link AiFeature#ASSISTANT}. */
@Component
public class GeminiAssistantModel implements AssistantModel {

    private final GeminiJsonClient gemini;

    public GeminiAssistantModel(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public boolean configured() {
        return gemini.configured();
    }

    @Override
    public JsonNode generate(Map<String, Object> body) {
        return gemini.generateRaw(AiFeature.ASSISTANT, body);
    }
}
