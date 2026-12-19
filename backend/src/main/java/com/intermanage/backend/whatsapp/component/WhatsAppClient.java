package com.intermanage.backend.whatsapp.component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.whatsapp.dto.WhatsAppGroup;

import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Serwis WhatsApp (folder {@code whatsapp/}, osobny kontener bez portu na zewnątrz): połączenie jak WhatsApp Web,
 * jedna sesja na sklep. WhatsApp nie ma oficjalnego API do zwykłych grup.
 */
@Component
public class WhatsAppClient {

    /** Serwis nie odpowiada albo odmówił; komunikat idzie do użytkownika. {@code status} 0 = brak odpowiedzi. */
    public static class WhatsAppException extends RuntimeException {

        private final int status;

        public WhatsAppException(int status, String message) {
            super(message);
            this.status = status;
        }

        public int getStatus() {
            return status;
        }
    }

    public record Session(String state, String qr, String phone, String name, String error) {
    }

    private static final Duration SHORT = Duration.ofSeconds(15);
    /** Lista grup i wysyłka czekają na serwer WhatsApp (zdjęcie: wysłanie pliku i potwierdzenie). */
    private static final Duration LONG = Duration.ofSeconds(90);

    private final JsonMapper json;
    private final String url;
    private final String token;
    // HTTP/1.1: serwis nie obsługuje h2c, a domyślny klient Javy próbowałby przejść na HTTP/2.
    private final HttpClient http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5)).build();

    public WhatsAppClient(JsonMapper json, @Value("${app.whatsapp.url:}") String url,
            @Value("${app.whatsapp.token:}") String token) {
        this.json = json;
        this.url = url.strip().replaceAll("/+$", "");
        this.token = token.strip();
    }

    public boolean configured() {
        return !url.isEmpty() && !token.isEmpty();
    }

    public Session session(UUID storeId) {
        return session(call("GET", storeId, "", null, SHORT));
    }

    public Session connect(UUID storeId) {
        return session(call("POST", storeId, "/connect", null, SHORT));
    }

    public Session disconnect(UUID storeId) {
        return session(call("DELETE", storeId, "", null, LONG));
    }

    public List<WhatsAppGroup> groups(UUID storeId) {
        List<WhatsAppGroup> groups = new ArrayList<>();
        for (JsonNode group : call("GET", storeId, "/groups", null, LONG)) {
            groups.add(new WhatsAppGroup(group.path("id").asString(""), group.path("name").asString("")));
        }
        return groups;
    }

    /** {@code messageId} stały dla tej samej wiadomości: ponowienie nie pokaże jej w grupie drugi raz. */
    public void sendText(UUID storeId, String groupId, String messageId, String text) {
        call("POST", storeId, "/messages", Map.of("groupId", groupId, "messageId", messageId, "text", text), LONG);
    }

    /** Zdjęcie obrócone przez serwis o {@code rotation} stopni w prawo. */
    public void sendImage(UUID storeId, String groupId, String messageId, byte[] image, int rotation) {
        call("POST", storeId, "/messages", Map.of("groupId", groupId, "messageId", messageId, "image",
                Base64.getEncoder().encodeToString(image), "rotation", rotation), LONG);
    }

    private static Session session(JsonNode node) {
        return new Session(node.path("state").asString("DISCONNECTED"), text(node, "qr"), text(node, "phone"),
                text(node, "name"), text(node, "error"));
    }

    private static String text(JsonNode node, String field) {
        JsonNode value = node.path(field);
        return value.isString() ? value.asString() : null;
    }

    private JsonNode call(String method, UUID storeId, String path, Object body, Duration timeout) {
        if (!configured()) {
            throw new WhatsAppException(0, "Serwer nie ma połączenia z WhatsApp");
        }
        HttpRequest request = HttpRequest.newBuilder(URI.create(url + "/sessions/" + storeId + path)).timeout(timeout)
                .header("Authorization", "Bearer " + token).header("Content-Type", "application/json")
                .method(method, body == null ? HttpRequest.BodyPublishers.noBody()
                        : HttpRequest.BodyPublishers.ofByteArray(json.writeValueAsBytes(body)))
                .build();
        try {
            HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString());
            JsonNode answer = json.readTree(response.body());
            if (response.statusCode() != 200) {
                throw new WhatsAppException(response.statusCode(),
                        answer.path("message").asString("WhatsApp nie odpowiada"));
            }
            return answer;
        } catch (IOException | JacksonException e) {
            throw new WhatsAppException(0, "Serwis WhatsApp nie odpowiada. Spróbuj za chwilę");
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new WhatsAppException(0, "Przerwano połączenie z WhatsApp");
        }
    }
}
