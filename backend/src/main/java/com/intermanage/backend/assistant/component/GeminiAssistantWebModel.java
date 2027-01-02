package com.intermanage.backend.assistant.component;

import java.util.Map;

import org.springframework.stereotype.Component;

import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;

@Component
public class GeminiAssistantWebModel implements AssistantWebModel {

    private final GeminiJsonClient gemini;

    public GeminiAssistantWebModel(GeminiJsonClient gemini) {
        this.gemini = gemini;
    }

    @Override
    public JsonNode generate(Map<String, Object> body) {
        return gemini.generateRaw(AiFeature.WEB_SEARCH, body);
    }
}
