package com.intermanage.backend.ai.component;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.Map;
import java.util.Set;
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
 * Zapytanie do Gemini ({@code generateContent}) dla wszystkich funkcji: model wybiera {@link AiModels}, zużycie tokenów
 * zapisuje {@link AiUsageMeter}. Przeciążenie i limit (429, 5xx) ponawia łącznie najwyżej {@code retry-budget}
 * czekania, a gdy wybrany model dalej nie odpowiada, to samo zapytanie dostaje mały model ({@link AiModels#fallback}).
 */
@Component
public class GeminiJsonClient {

    private static final Logger log = LoggerFactory.getLogger(GeminiJsonClient.class);
    private static final Pattern RETRY_DELAY = Pattern.compile(
            "\"retryDelay\"\\s*:\\s*\"([0-9.]+)s\"|retry in ([0-9.]+)s");
    private static final Duration FIRST_WAIT = Duration.ofSeconds(2);

    /** Przeciążenie, limit albo brak odpowiedzi: inny model może odpowiedzieć na to samo zapytanie. */
    private static final class Overloaded extends Unavailable {
        Overloaded(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Model niedostępny albo odpowiedź nieczytelna; komunikat po polsku do pokazania użytkownikowi. */
    public static class Unavailable extends RuntimeException {
        public Unavailable(String message) {
            super(message);
        }

        public Unavailable(String message, Throwable cause) {
            super(message, cause);
        }
    }

    /** Funkcje liczone w tle, z długą odpowiedzią: nikt nie czeka na nią przy żądaniu. */
    private static final Set<AiFeature> LONG = Set.of(AiFeature.STOCKTAKE_ANOMALIES);
    private static final Duration LONG_READ_TIMEOUT = Duration.ofMinutes(4);

    private final RestClient rest;
    private final RestClient longRest;
    private final JsonMapper json;
    private final String apiKey;
    private final Duration retryBudget;
    private final AiUsageMeter usageMeter;
    private final AiModels models;

    public GeminiJsonClient(JsonMapper json, AiUsageMeter usageMeter, AiModels models,
            @Value("${app.ai.gemini.base-url}") String baseUrl,
            @Value("${app.ai.gemini.api-key:}") String apiKey,
            @Value("${app.ai.gemini.read-timeout}") Duration readTimeout,
            @Value("${app.ai.gemini.retry-budget}") Duration retryBudget) {
        this.rest = client(baseUrl, readTimeout);
        this.longRest = client(baseUrl, LONG_READ_TIMEOUT);
        this.json = json;
        this.usageMeter = usageMeter;
        this.models = models;
        this.apiKey = apiKey == null ? "" : apiKey.strip();
        this.retryBudget = retryBudget;
    }

    private static RestClient client(String baseUrl, Duration readTimeout) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(10));
        requestFactory.setReadTimeout(readTimeout);
        return RestClient.builder().baseUrl(baseUrl).requestFactory(requestFactory).build();
    }

    public boolean configured() {
        return !apiKey.isEmpty();
    }

    /** Odpowiedź modelu (tekst bez części „thought”) jako JSON. */
    public JsonNode generate(AiFeature feature, Map<String, Object> body) {
        if (!configured()) {
            throw new Unavailable("Model AI nie jest skonfigurowany (brak klucza Gemini)");
        }
        return answer(send(feature, body));
    }

    /**
     * Cała odpowiedź {@code generateContent} (kandydaci z częściami, także wywołania funkcji i ich podpisy), dla
     * rozmowy z narzędziami, gdzie odpowiedź modelu wraca do niego bez zmian w kolejnym zapytaniu.
     */
    public JsonNode generateRaw(AiFeature feature, Map<String, Object> body) {
        if (!configured()) {
            throw new Unavailable("Asystent AI nie jest skonfigurowany (brak klucza Gemini)");
        }
        return send(feature, body);
    }

    private JsonNode send(AiFeature feature, Map<String, Object> body) {
        String payload = json.writeValueAsString(body);
        String model = models.of(feature);
        String fallback = models.fallback(feature);
        if (fallback.equals(model)) {
            return post(model, feature, payload, retryBudget);
        }
        // Czekanie dzielą po połowie oba modele, żeby osoba przy ekranie nie czekała dwa razy dłużej.
        Duration budget = retryBudget.dividedBy(2);
        try {
            return post(model, feature, payload, budget);
        } catch (Overloaded e) {
            if (fallback.isEmpty()) {
                throw e;
            }
            log.info("{}: {} nie odpowiada ({}), pytam {}", feature, model, e.getMessage(), fallback);
            return post(fallback, feature, payload, budget);
        }
    }

    private JsonNode post(String model, AiFeature feature, String payload, Duration budget) {
        Instant deadline = Instant.now().plus(budget);
        Duration wait = FIRST_WAIT;
        while (true) {
            try {
                JsonNode response = (LONG.contains(feature) ? longRest : rest).post().uri("/models/{model}:generateContent", model)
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
                    throw new Overloaded(status == 429 ? "Model chwilowo przekroczył limit zapytań"
                            : "Model jest chwilowo przeciążony", e);
                }
                log.info("Gemini HTTP {} przy {}, ponawiam za {} s", status, feature, delay.toSeconds());
                sleep(delay);
                wait = wait.multipliedBy(2);
            } catch (ResourceAccessException e) {
                throw new Overloaded("Model nie odpowiedział", e);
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
        String seconds = matcher.group(1) != null ? matcher.group(1) : matcher.group(2);
        return Duration.ofMillis(new BigDecimal(seconds).movePointRight(3).longValue()).plusSeconds(1);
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
