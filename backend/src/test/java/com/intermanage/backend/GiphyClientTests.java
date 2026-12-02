package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.intermanage.backend.chat.component.GiphyClient;
import com.intermanage.backend.chat.dto.ChatDtos;
import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.json.JsonMapper;

/** Klient GIPHY na lokalnym serwerze HTTP z odpowiedziami jak z api.giphy.com/v1/gifs. */
class GiphyClientTests {

    private static final String SEARCH = """
            {"data":[
              {"id":"abc123","title":"Brawo GIF by Test","images":{
                "fixed_width_small":{"url":"https://media2.giphy.com/media/abc123/100w.gif","width":"100",
                  "height":"75","webp":"https://media2.giphy.com/media/abc123/100w.webp"}}},
              {"id":"zly","title":"Spoza GIPHY","images":{
                "fixed_width_small":{"url":"https://example.com/zly.gif","width":"100","height":"100"}}},
              {"id":"def456","title":"","images":{
                "fixed_width":{"url":"https://media1.giphy.com/media/def456/200w.gif","width":"200","height":"150"}}}
            ],"pagination":{"total_count":100,"count":3,"offset":0}}""";

    private final List<String> requests = new CopyOnWriteArrayList<>();
    private HttpServer server;

    @AfterEach
    void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void searchesKeepsOnlyGiphyMediaAndCachesResults() throws IOException {
        GiphyClient client = client("klucz");

        ChatDtos.GifPage page = client.search("  brawo  ", 0);

        assertThat(page.configured()).isTrue();
        assertThat(page.items()).extracting(ChatDtos.Gif::id).containsExactly("abc123", "def456");
        assertThat(page.items().getFirst().previewUrl()).isEqualTo("https://media2.giphy.com/media/abc123/100w.webp");
        assertThat(page.items().getFirst().previewGifUrl()).isEqualTo("https://media2.giphy.com/media/abc123/100w.gif");
        assertThat(page.items().getFirst().width()).isEqualTo(100);
        assertThat(page.items().get(1).height()).isEqualTo(150);
        assertThat(page.nextOffset()).isEqualTo(3);
        assertThat(requests).hasSize(1);
        assertThat(requests.getFirst()).startsWith("/search?").contains("q=brawo", "lang=pl", "api_key=klucz");

        client.search("Brawo", 0);
        assertThat(requests).hasSize(1);

        client.search("", 0);
        assertThat(requests.getLast()).startsWith("/trending?");
    }

    @Test
    void withoutKeyNothingIsAsked() throws IOException {
        GiphyClient client = client("");

        assertThat(client.search("brawo", 0).configured()).isFalse();
        assertThatThrownBy(() -> client.download("abc123")).isInstanceOf(GiphyClient.Unavailable.class);
        assertThat(requests).isEmpty();
    }

    @Test
    void rejectedKeyIsReported() throws IOException {
        GiphyClient client = client("zly");

        assertThatThrownBy(() -> client.search("brawo", 0)).isInstanceOf(GiphyClient.Unavailable.class)
                .hasMessageContaining("klucz");
    }

    @Test
    void downloadDoesNotFetchFilesOutsideGiphy() throws IOException {
        GiphyClient client = client("klucz");

        assertThatThrownBy(() -> client.download("abc123")).isInstanceOf(GiphyClient.Unavailable.class);
        assertThatThrownBy(() -> client.download("../etc")).isInstanceOf(IllegalArgumentException.class);
        assertThat(requests).containsExactly("/abc123?api_key=klucz");
    }

    @Test
    void gifIsSentInOriginalSizeUnlessItIsOverTheLimit() {
        var json = JsonMapper.builder().build();
        String small = """
                {"original":{"url":"https://media1.giphy.com/media/x/giphy.gif","size":"900000"},
                 "fixed_height":{"url":"https://media1.giphy.com/media/x/200.gif","size":"200000"}}""";
        assertThat(GiphyClient.rendition(json.readTree(small))).endsWith("/giphy.gif");

        String large = """
                {"original":{"url":"https://media1.giphy.com/media/x/giphy.gif","size":"9000000"},
                 "downsized_large":{"url":"https://media1.giphy.com/media/x/large.gif","size":"6000000"},
                 "downsized_medium":{"url":"https://media1.giphy.com/media/x/medium.gif","size":"3500000"},
                 "fixed_height":{"url":"https://media1.giphy.com/media/x/200.gif","size":"200000"}}""";
        assertThat(GiphyClient.rendition(json.readTree(large))).endsWith("/medium.gif");
    }

    private GiphyClient client(String key) throws IOException {
        server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
        server.createContext("/", exchange -> {
            String query = exchange.getRequestURI().getRawQuery();
            requests.add(exchange.getRequestURI().getRawPath() + (query == null ? "" : "?" + query));
            byte[] body;
            int status = 200;
            if (query != null && query.contains("api_key=zly")) {
                status = 403;
                body = "{}".getBytes(StandardCharsets.UTF_8);
            } else if (exchange.getRequestURI().getPath().equals("/abc123")) {
                // Plik wskazany przez API spoza serwerów GIPHY: nie może zostać pobrany.
                body = """
                        {"data":{"id":"abc123","title":"Brawo","images":{
                          "fixed_height":{"url":"http://localhost/abc.gif","size":"1000"}}}}"""
                        .getBytes(StandardCharsets.UTF_8);
            } else {
                body = SEARCH.getBytes(StandardCharsets.UTF_8);
            }
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(status, body.length);
            exchange.getResponseBody().write(body);
            exchange.close();
        });
        server.start();
        return new GiphyClient(JsonMapper.builder().build(),
                "http://localhost:" + server.getAddress().getPort() + "/", key, Duration.ofSeconds(5));
    }
}
