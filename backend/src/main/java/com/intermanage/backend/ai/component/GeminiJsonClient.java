package com.intermanage.backend.ai.component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

import com.intermanage.backend.ai.entity.AiFeature;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Zapytanie do Gemini ({@code generateContent}) z odpowiedzią JSON według schematu, dla odczytu zdjęć
 * ({@code app.ai.gemini.scan-read-timeout}). Przeciążenie i limit (429, 5xx) ponawia łącznie najwyżej
 * {@code retry-budget} czekania, zużycie tokenów zapisuje {@link AiUsageMeter}. Odczyt WZ mięsa ma jeszcze własną kopię
 * tej logiki ({@code GeminiMeatScanReader}); nowe odczyty korzystają z tej klasy.
 */
@Component
public class GeminiJsonClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiJsonClient.class);
    private static final Pattern RETRY_DELAY = Pattern.compile("\"retryDelay\"\\s*:\\s*\"([0-9.]+)s\"");
    private static final Duration FIRST_WAIT = Duration.ofSeconds(2);

    /** Model niedostępny albo odpowiedź nieczytelna; komunikat po polsku do pokazania użytkownikowi. */
    public static class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }

        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final RestClient rest;
    private final JsonMapper json;
    private final String apiKey;
    private final Duration retryBudget;
    private final AiUsageMeter usageMeter;

    public GeminiJsonClient(JsonMapper json, AiUsageMeter usageMeter,
            @Value("${app.ai.gemini.base-url}") String baseUrl,
            @Value("${app.ai.gemini.api-key:}") String apiKey,
            @Value("${app.ai.gemini.scan-read-timeout}") Duration readTimeout,
            @Value("${app.ai.gemini.retry-budget}") Duration retryBudget) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(10));
        requestFactory.setReadTimeout(readTimeout);
        this.rest = RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
        this.json = json;
        this.usageMeter = usageMeter;
        this.apiKey = apiKey == null ? "" : apiKey.strip();
        this.retryBudget = retryBudget;
    }

    public boolean configured() {
        return !apiKey.isEmpty();
    }

    /** Odpowiedź modelu (tekst bez części „thought”) jako JSON. */
    public JsonNode generate(String model, AiFeature feature, Map<String, Object> body) {
        if (!configured()) {
            throw new Unavailable("Odczyt zdjęć nie jest skonfigurowany (brak klucza Gemini)");
        }
        return answer(post(model, feature, body));
    }

    /**
     * Cała odpowiedź {@code generateContent} (kandydaci z częściami, także wywołania funkcji i ich podpisy), dla
     * rozmowy z narzędziami, gdzie odpowiedź modelu wraca do niego bez zmian w kolejnym zapytaniu.
     */
    public JsonNode generateRaw(String model, AiFeature feature, Map<String, Object> body) {
        if (!configured()) {
            throw new Unavailable("Asystent AI nie jest skonfigurowany (brak klucza Gemini)");
        }
        return post(model, feature, body);
    }

    private JsonNode post(String model, AiFeature feature, Map<String, Object> body) {
        Instant deadline = Instant.now().plus(retryBudget);
        Duration wait = FIRST_WAIT;
        String payload = json.writeValueAsString(body);
        while (true) {
            try {
                JsonNode response = rest.post().uri("/models/{model}:generateContent", model)
                        .header("x-goog-api-key", apiKey)
                        .contentType(MediaType.APPLICATION_JSON)
                        .body(payload)
                        .retrieve().body(JsonNode.class);
                usageMeter.record(feature, model, response);
                return response;
            } catch (RestClientResponseException e) {
                int status = e.getStatusCode().value();
                if (status != 429 && !e.getStatusCode().is5xxServerError()) {
                    log.warn("Gemini odrzucił zapytanie {}: HTTP {} {}", feature, status,
                            abbreviate(e.getResponseBodyAsString()));
                    throw new Unavailable("Model odrzucił zapytanie (HTTP " + status + ")", e);
                }
                Duration delay = retryDelay(e.getResponseBodyAsString(), wait);
                if (Instant.now().plus(delay).isAfter(deadline)) {
                    throw new Unavailable(status == 429 ? "Model chwilowo przekroczył limit zapytań"
                            : "Model jest chwilowo przeciążony", e);
                }
                log.info("Gemini HTTP {} przy {}, ponawiam za {} s", status, feature, delay.toSeconds());
                sleep(delay);
                wait = wait.multipliedBy(2);
            } catch (ResourceAccessException e) {
                throw new Unavailable("Model nie odpowiedział", e);
            }
        }
    }

    private JsonNode answer(JsonNode response) {
        StringBuilder text = new StringBuilder();
        for (JsonNode part : response.path("candidates").path(0).path("content").path("parts")) {
            if (!part.path("thought").asBoolean(false) && part.has("text")) {
                text.append(part.path("text").asString());
            }
        }
        if (text.isEmpty()) {
            throw new Unavailable("Model nie zwrócił odpowiedzi");
        }
        try {
            return json.readTree(text.toString());
        } catch (RuntimeException e) {
            throw new Unavailable("Model zwrócił nieczytelną odpowiedź", e);
        }
    }

    private static Duration retryDelay(String body, Duration fallback) {
        Matcher matcher = RETRY_DELAY.matcher(body == null ? "" : body);
        if (!matcher.find()) {
            return fallback;
        }
        return Duration.ofMillis(new BigDecimal(matcher.group(1)).movePointRight(3).longValue()).plusSeconds(1);
    }

    private static void sleep(Duration delay) {
        try {
            Thread.sleep(delay);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new Unavailable("Przerwano oczekiwanie na model", e);
        }
    }

    private static String abbreviate(String text) {
        return text == null ? "" : text.length() > 300 ? text.substring(0, 300) + "…" : text;
    }
}
