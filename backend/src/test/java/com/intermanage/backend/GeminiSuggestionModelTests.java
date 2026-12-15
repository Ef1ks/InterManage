package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.atomic.AtomicInteger;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.intermanage.backend.ai.component.AiModels;
import com.intermanage.backend.ai.component.AiUsageMeter;
import com.intermanage.backend.ai.component.GeminiJsonClient;
import com.intermanage.backend.ai.repository.AiUsageRepository;
import com.intermanage.backend.dataentry.component.GeminiSuggestionModel;
import com.intermanage.backend.dataentry.component.SuggestionModel;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;

/** Klient Gemini na lokalnym serwerze HTTP: odpowiedź JSON, ponowienie po 503, mały model jako zapas i rezygnacja po budżecie czekania. */
class GeminiSuggestionModelTests {

    private static final String ANSWER = """
            {"candidates":[{"content":{"parts":[{"text":"{\\"items\\":[{\\"id\\":0,\\"name\\":\\"SER 350G\\",\
            \\"brand\\":\\"SERPOL\\",\\"subfamily\\":\\"254302\\",\\"alternatives\\":[\\"254301\\"],\
            \\"confidence\\":0.92,\\"unit\\":\\"kg\\",\\"net_content\\":0.35,\\"deposit\\":true}]}"}]}}]}""";
    private static final String OVERLOADED = """
            {"error":{"code":503,"message":"The model is overloaded","details":[{"retryDelay":"0s"}]}}""";

    private final Queue<Object[]> responses = new ConcurrentLinkedQueue<>();
    private final AtomicInteger calls = new AtomicInteger();
    private final Queue<String> paths = new ConcurrentLinkedQueue<>();
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void retriesOverloadedModelAndReadsAnswer() throws IOException {
        responses.add(new Object[] {503, OVERLOADED});
        responses.add(new Object[] {200, ANSWER});
        List<SuggestionModel.Answer> answers = model(Duration.ofSeconds(10)).suggest("zasady", "pozycje");

        assertThat(calls.get()).isEqualTo(2);
        assertThat(answers).singleElement().satisfies(answer -> {
            assertThat(answer.subfamily()).isEqualTo("254302");
            assertThat(answer.alternatives()).containsExactly("254301");
            assertThat(answer.confidence()).isEqualTo(0.92);
            assertThat(answer.netContent()).isEqualByComparingTo("0.35");
            assertThat(answer.deposit()).isTrue();
        });
    }

    @Test
    void givesUpAfterRetryBudget() throws IOException {
        for (int i = 0; i < 10; i++) {
            responses.add(new Object[] {503, OVERLOADED});
        }
        assertThatThrownBy(() -> model(Duration.ofMillis(1500)).suggest("zasady", "pozycje"))
                .isInstanceOf(SuggestionModel.Unavailable.class)
                .hasMessageContaining("przeciążony");

        responses.clear();
        responses.add(new Object[] {400, "{\"error\":{\"message\":\"bad\"}}"});
        assertThatThrownBy(() -> model(Duration.ofSeconds(10)).suggest("zasady", "pozycje"))
                .isInstanceOf(SuggestionModel.Unavailable.class)
                .hasMessageContaining("HTTP 400");
    }

    /** Wybrany model przeciążony: po swoim czekaniu to samo zapytanie dostaje mały model; odrzucone (400) nie. */
    @Test
    void asksLightModelWhenChosenOneIsOverloaded() throws IOException {
        responses.add(new Object[] {503, "{}"});
        responses.add(new Object[] {200, ANSWER});
        GeminiSuggestionModel model = model(Duration.ofSeconds(1), "DATA_ENTRY_SUGGESTIONS=gemini-strong");
        assertThat(model.name()).isEqualTo("gemini-strong");
        assertThat(model.suggest("zasady", "pozycje")).hasSize(1);
        assertThat(paths).containsExactly("/models/gemini-strong:generateContent",
                "/models/gemini-lite:generateContent");

        responses.add(new Object[] {400, "{}"});
        assertThatThrownBy(() -> model.suggest("zasady", "pozycje")).hasMessageContaining("HTTP 400");
        assertThat(calls.get()).isEqualTo(3);
    }

    @Test
    void withoutKeyIsUnavailable() {
        GeminiSuggestionModel model = model("http://localhost:1", "", "", Duration.ofSeconds(1));
        assertThat(model.available()).isFalse();
        assertThatThrownBy(() -> model.suggest("a", "b")).isInstanceOf(SuggestionModel.Unavailable.class);
    }

    private GeminiSuggestionModel model(Duration retryBudget) throws IOException {
        return model(retryBudget, "");
    }

    private GeminiSuggestionModel model(Duration retryBudget, String features) throws IOException {
        if (server == null) {
            server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                calls.incrementAndGet();
                paths.add(exchange.getRequestURI().getPath());
                exchange.getRequestBody().readAllBytes();
                Object[] response = responses.poll();
                byte[] body = ((String) response[1]).getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders((Integer) response[0], body.length);
                exchange.getResponseBody().write(body);
                exchange.close();
            });
            server.start();
        }
        return model("http://localhost:" + server.getAddress().getPort(), "klucz", features, retryBudget);
    }

    private static GeminiSuggestionModel model(String url, String key, String features, Duration retryBudget) {
        JsonMapper json = JsonMapper.builder().build();
        AiModels models = new AiModels("", "gemini-lite", features);
        return new GeminiSuggestionModel(new GeminiJsonClient(json, new AiUsageMeter(mock(AiUsageRepository.class)),
                models, url, key, Duration.ofSeconds(5), retryBudget), models, "low");
    }
}
