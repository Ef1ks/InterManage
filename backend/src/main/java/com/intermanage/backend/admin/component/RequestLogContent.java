package com.intermanage.backend.admin.component;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.StringJoiner;

import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;

import com.intermanage.backend.admin.entity.LogText;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.Part;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/**
 * Parametry i treść żądania do logów panelu, bez sekretów. Wartości pól o nazwach jak hasło, PIN, token, klucz API,
 * sekret (a na ścieżkach logowania też {@code code}, czyli kod z aplikacji) zastępuje {@value #MASK}. Długie napisy
 * (zdjęcia w base64, zawartość plików) skraca do liczby znaków, długie listy do pierwszych {@value #MAX_ITEMS}
 * pozycji. Z plików wysyłanych formularzem zapisuje tylko nazwę i rozmiar.
 */
@Component
public class RequestLogContent {

    public static final int QUERY_LENGTH = 2_000;
    public static final int BODY_LENGTH = 8_000;
    /** Ile bajtów treści żądania trzymać w pamięci (więcej i tak nie trafi do logu po skróceniu). */
    public static final int CACHE_LIMIT = 64 * 1024;
    static final String MASK = "***";
    private static final int MAX_STRING = 300;
    private static final int MAX_ITEMS = 50;
    private static final Set<String> SECRET_PARTS = Set.of("password", "passwd", "haslo", "secret", "token",
            "apikey", "privatekey", "passphrase", "authorization", "cookie", "credential", "totp", "pesel", "iban",
            "bankaccount");

    private final JsonMapper json;

    public RequestLogContent(JsonMapper json) {
        this.json = json;
    }

    /** Czy pole o tej nazwie ukryć ({@code code} tylko na ścieżkach logowania, gdzie to kod z aplikacji). */
    static boolean secret(String name, boolean authPath) {
        String key = name.toLowerCase(Locale.ROOT).replace("_", "").replace("-", "");
        if (key.endsWith("pin") || key.endsWith("otp") || (authPath && key.endsWith("code"))) {
            return true;
        }
        return SECRET_PARTS.stream().anyMatch(key::contains);
    }

    static boolean authPath(String path) {
        return path != null && (path.startsWith("/api/auth/") || path.startsWith("/api/admin/auth/"));
    }

    /** Parametry z adresu po {@code ?}, odkodowane, z ukrytymi sekretami. */
    public String query(HttpServletRequest request) {
        String raw = request.getQueryString();
        if (raw == null || raw.isEmpty()) {
            return null;
        }
        boolean auth = authPath(request.getRequestURI());
        StringJoiner out = new StringJoiner("&");
        for (String pair : raw.split("&")) {
            int eq = pair.indexOf('=');
            String name = decode(eq < 0 ? pair : pair.substring(0, eq));
            String value = eq < 0 ? null : decode(pair.substring(eq + 1));
            out.add(value == null ? name : name + "=" + (secret(name, auth) ? MASK : shorten(value)));
        }
        return LogText.cut(out.toString(), QUERY_LENGTH);
    }

    /**
     * Treść żądania zmieniającego dane. {@code cached}: bajty przeczytane przez aplikację (najwyżej
     * {@link #CACHE_LIMIT}), {@code null}, gdy treści nie buforowano (formularz z plikami).
     */
    public String body(HttpServletRequest request, byte[] cached) {
        String type = request.getContentType();
        if (type == null) {
            return null;
        }
        boolean auth = authPath(request.getRequestURI());
        try {
            MediaType media = MediaType.parseMediaType(type);
            if (MediaType.MULTIPART_FORM_DATA.includes(media)) {
                return LogText.cut(parts(request, auth), BODY_LENGTH);
            }
            if (cached == null || cached.length == 0) {
                return null;
            }
            String text = new String(cached, StandardCharsets.UTF_8);
            boolean truncated = request.getContentLengthLong() > cached.length;
            if (media.isCompatibleWith(MediaType.APPLICATION_JSON) || media.getSubtype().endsWith("+json")) {
                return LogText.cut(truncated ? "[treść JSON, " + size(request.getContentLengthLong()) + "]"
                        : json(text, auth), BODY_LENGTH);
            }
            if (MediaType.APPLICATION_FORM_URLENCODED.includes(media)) {
                return LogText.cut(form(text, auth), BODY_LENGTH);
            }
            if ("text".equals(media.getType())) {
                return LogText.cut(text, BODY_LENGTH);
            }
            return "[dane " + media.getType() + "/" + media.getSubtype() + ", "
                    + size(Math.max(request.getContentLengthLong(), cached.length)) + "]";
        } catch (RuntimeException e) {
            return "[treść nieczytelna]";
        }
    }

    private String json(String text, boolean auth) {
        try {
            JsonNode node = json.readTree(text);
            return json.writeValueAsString(clean(node, auth));
        } catch (JacksonException e) {
            return "[niepoprawny JSON, " + size(text.length()) + "]";
        }
    }

    private JsonNode clean(JsonNode node, boolean auth) {
        if (node instanceof ObjectNode object) {
            ObjectNode out = json.getNodeFactory().objectNode();
            for (Map.Entry<String, JsonNode> field : object.properties()) {
                boolean hide = secret(field.getKey(), auth) && !field.getValue().isNull();
                out.set(field.getKey(), hide ? json.getNodeFactory().stringNode(MASK) : clean(field.getValue(), auth));
            }
            return out;
        }
        if (node instanceof ArrayNode array) {
            int size = array.size();
            ArrayNode out = json.getNodeFactory().arrayNode();
            for (int i = 0; i < Math.min(size, MAX_ITEMS); i++) {
                out.add(clean(array.get(i), auth));
            }
            if (size > MAX_ITEMS) {
                out.add("… jeszcze " + (size - MAX_ITEMS) + " pozycji");
            }
            return out;
        }
        if (node.isString() && node.asString().length() > MAX_STRING) {
            return json.getNodeFactory().stringNode(shorten(node.asString()));
        }
        return node;
    }

    private static String form(String text, boolean auth) {
        StringJoiner out = new StringJoiner("&");
        for (String pair : text.split("&")) {
            int eq = pair.indexOf('=');
            String name = decode(eq < 0 ? pair : pair.substring(0, eq));
            String value = eq < 0 ? "" : decode(pair.substring(eq + 1));
            out.add(name + "=" + (secret(name, auth) ? MASK : shorten(value)));
        }
        return out.toString();
    }

    private static String parts(HttpServletRequest request, boolean auth) {
        Collection<Part> parts;
        try {
            parts = request.getParts();
        } catch (Exception e) {
            return "[formularz z plikami, " + size(request.getContentLengthLong()) + "]";
        }
        StringJoiner out = new StringJoiner(", ");
        for (Part part : parts) {
            if (part.getSubmittedFileName() != null) {
                out.add(part.getName() + ": plik „" + part.getSubmittedFileName() + "” (" + size(part.getSize())
                        + ")");
            } else if (secret(part.getName(), auth)) {
                out.add(part.getName() + "=" + MASK);
            } else {
                out.add(part.getName() + "=" + partText(part));
            }
        }
        return out.toString();
    }

    private static String partText(Part part) {
        if (part.getSize() > CACHE_LIMIT) {
            return "[" + size(part.getSize()) + "]";
        }
        try (var in = part.getInputStream()) {
            return shorten(new String(in.readAllBytes(), StandardCharsets.UTF_8));
        } catch (Exception e) {
            return "[" + size(part.getSize()) + "]";
        }
    }

    private static String shorten(String value) {
        return value.length() > MAX_STRING ? "[" + value.length() + " znaków]" : value;
    }

    private static String decode(String value) {
        try {
            return URLDecoder.decode(value, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException e) {
            return value;
        }
    }

    static String size(long bytes) {
        if (bytes < 0) {
            return "rozmiar nieznany";
        }
        if (bytes < 1024) {
            return bytes + " B";
        }
        if (bytes < 1024 * 1024) {
            return bytes / 1024 + " KB";
        }
        return String.format(Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0)).replace('.', ',');
    }
}
