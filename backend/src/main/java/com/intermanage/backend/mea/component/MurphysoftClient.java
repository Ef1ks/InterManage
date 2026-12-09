package com.intermanage.backend.mea.component;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpRequest.BodyPublishers;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.StoreTime;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Klient REST portalu Grupy Muszkieterów (api.grupamuszkieterow.pl). Logowanie: token z {@code keyTMP = md5(md5(KEY) +
 * md5(yyyyMMdd))} przez {@code /authshop/}, ważny godzinę; potem listy (MEA, dokumenty BL) tym tokenem. KEY sklep bierze
 * z portalu „Moje konto -> API"; {@code appKEY} identyfikuje aplikację. SECRET nie bierze udziału w logowaniu.
 */
@Component
public class MurphysoftClient {

    /**
     * Usługa niedostępna: brak/odrzucony klucz, błąd sieci albo serwera portalu. Komunikat idzie do użytkownika.
     * {@code status}: kod HTTP odpowiedzi portalu, 0 bez odpowiedzi (sieć).
     */
    public static class Unavailable extends RuntimeException {
        private final int status;

        public Unavailable(String message) {
            this(message, 0);
        }

        public Unavailable(String message, int status) {
            super(message);
            this.status = status;
        }

        /** Portal odpowiedział i odrzucił zapytanie (4xx), np. formularza MEA nie ma; ponawianie od razu nic nie da. */
        public boolean rejected() {
            return status >= 400 && status < 500;
        }
    }

    /** Token dostępu z jego czasem wygaśnięcia (strefa sklepu). */
    public record Token(String value, Instant expiresAt) {
    }

    private static final Logger log = LoggerFactory.getLogger(MurphysoftClient.class);
    private static final DateTimeFormatter STOP_FORMAT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    private final HttpClient http;
    private final JsonMapper json;
    private final String baseUrl;
    private final String appKey;
    private final Duration timeout;

    public MurphysoftClient(JsonMapper json, @Value("${app.mea.base-url}") String baseUrl,
            @Value("${app.mea.app-key}") String appKey, @Value("${app.mea.timeout}") Duration timeout) {
        this.json = json;
        this.baseUrl = baseUrl.endsWith("/") ? baseUrl : baseUrl + "/";
        this.appKey = appKey;
        this.timeout = timeout;
        this.http = HttpClient.newBuilder().connectTimeout(timeout).build();
    }

    public boolean configured() {
        return appKey != null && !appKey.isBlank();
    }

    /** Loguje sklep kluczem API i zwraca token dostępu. */
    public Token authorize(int shopId, String apiKey) {
        String ymd = LocalDateTime.now(StoreTime.ZONE).format(DateTimeFormatter.BASIC_ISO_DATE);
        String keyTmp = md5(md5(apiKey) + md5(ymd));
        JsonNode body = post("authshop/", Map.of(
                "appKEY", appKey,
                "shopID", Integer.toString(shopId),
                "keyTMP", keyTmp));
        String token = body.path("token").asString("");
        if (!"ok".equalsIgnoreCase(body.path("info").asString("")) || token.isBlank()) {
            throw new Unavailable("Portal nie wydał tokenu. Sprawdź klucz API sklepu (Moje konto -> API)");
        }
        return new Token(token, parseStop(body.path("stop").asString("")));
    }

    /**
     * Lista MEA sklepu z nowego API ({@code /mea2/}, od 30.11.2026, jak eMEA 1.0.26.1119+): {@code status=wszystkie}
     * daje bieżące ({@code aktywne}, {@code do-rezerwacji}) i archiwum z ostatnich {@code day} dni:
     * {@code {"info":"ok","aktualizacja_od":…,"mea":[{numer, opis, status, rezerwacja_od/do, promocja_od/do, produkty,
     * rezerwacja_suma, pliki}]}}. Archiwum sięga tylko promocji z nowego systemu (od 17.10.2026).
     */
    public JsonNode meaList(int shopId, String token, int day) {
        JsonNode body = post("mea2/", Map.of(
                "appKEY", appKey,
                "shopID", Integer.toString(shopId),
                "token", token,
                "status", "wszystkie",
                "day", Integer.toString(day)));
        requireOk(body, "Portal nie oddał listy MEA");
        return body;
    }

    /**
     * Stara lista MEA ({@code /mea/}): od 2-3.12.2026 nie dostaje nowych MEA, ale ma archiwum z dwóch lat, którego
     * nowe API nie podaje. Obiekt id → {numer, tekst, promocja_od/do, rezerwacja_od/do, zamowienie}.
     */
    public JsonNode legacyMeaList(int shopId, String token, int day) {
        return post("mea/", Map.of(
                "appKEY", appKey,
                "shopID", Integer.toString(shopId),
                "token", token,
                "day", Integer.toString(day)));
    }

    /**
     * Formularz MEA z nowego API ({@code /mea2/mea/}, jak {@code GetMeaFileNoweApiJson} w eMEA): {@code mea}
     * (nagłówek), {@code oznaczenia} (id → kod i etykieta) i {@code produkty} (lp, itm, ean, ceny, rozrzuty R1-R8 z
     * datami, standy). Odpowiada też dla formularzy sprzed zmiany API.
     */
    public JsonNode meaForm(int shopId, String token, String number) {
        JsonNode body = post("mea2/mea/", Map.of(
                "appKEY", appKey,
                "shopID", Integer.toString(shopId),
                "token", token,
                "mea", number));
        requireOk(body, "Portal nie oddał formularza MEA " + number);
        return body;
    }

    /**
     * Lista dokumentów dostaw z bazy (BL) sklepu z ostatnich {@code day} dni (0 = dziś):
     * {@code {"date_document_from":…, "documents":{"<id>":{"name":"09516052152","date":"2026-11-14"}}, "info":"ok"}};
     * bez dokumentów pole {@code documents} nie istnieje.
     */
    public JsonNode blList(int shopId, String token, int day) {
        JsonNode body = post("documentbl/", Map.of(
                "appKEY", appKey,
                "shopID", Integer.toString(shopId),
                "token", token,
                "day", Integer.toString(day)));
        requireOk(body, "Portal nie oddał listy dokumentów z bazy");
        return body;
    }

    /**
     * Dokument BL jako JSON: {@code products} to obiekt id → linia z tymi samymi kluczami co kolumny pliku dostawy
     * z bazy (Sklep, Data_Bl, Nr_Bl, NrNosnika, ITM8, …).
     */
    public JsonNode blDocument(int shopId, String token, String document) {
        JsonNode body = post("documentbl/document/", Map.of(
                "appKEY", appKey,
                "shopID", Integer.toString(shopId),
                "token", token,
                "document", document));
        requireOk(body, "Portal nie oddał dokumentu " + document);
        return body;
    }

    private static void requireOk(JsonNode body, String message) {
        String info = body.path("info").asString("");
        if (!"ok".equalsIgnoreCase(info)) {
            throw new Unavailable(message + (info.isBlank() ? "" : " (" + info + ")"));
        }
    }

    /**
     * Pliki cadencier z portalu ({@code /cad/}), jak w eMEA: {@code top}, {@code cadencier}, {@code lst} i
     * {@code gazetki} = lista opisów gazetek {@code [{id, name, position, file:[{id, name, update_date, path}]}]}.
     */
    public JsonNode cadList(int shopId, String token) {
        return post("cad/", Map.of(
                "appKEY", appKey,
                "shopID", Integer.toString(shopId),
                "token", token));
    }

    /** Plik z listy {@code /cad/} ({@code /cad/download/}, ścieżka w Base64 jak w eMEA); pusty = brak uprawnień. */
    public byte[] cadFile(int shopId, String token, String path) {
        byte[] body = send("cad/download/", Map.of(
                "appKEY", appKey,
                "shopID", Integer.toString(shopId),
                "token", token,
                "file", Base64.getEncoder().encodeToString(path.getBytes(StandardCharsets.UTF_8))));
        if (body.length == 0) {
            throw new Unavailable("Portal nie oddał pliku " + path + " (brak uprawnień do pobrania)");
        }
        return body;
    }

    private JsonNode post(String path, Map<String, String> fields) {
        byte[] body = send(path, fields);
        try {
            return json.readTree(new String(body, StandardCharsets.UTF_8));
        } catch (RuntimeException exception) {
            throw new Unavailable("Nieczytelna odpowiedź z portalu Grupy Muszkieterów");
        }
    }

    private byte[] send(String path, Map<String, String> fields) {
        HttpRequest request = HttpRequest.newBuilder(URI.create(baseUrl + path))
                .timeout(timeout)
                .header("Content-Type", "application/x-www-form-urlencoded")
                .POST(BodyPublishers.ofString(form(fields), StandardCharsets.UTF_8))
                .build();
        HttpResponse<byte[]> response;
        try {
            response = http.send(request, HttpResponse.BodyHandlers.ofByteArray());
        } catch (IOException exception) {
            // HttpClient zgłasza nieudane połączenie jako ConnectException bez opisu, a przyczyna jest dopiero w cause.
            Throwable cause = exception;
            while (cause.getCause() != null && cause.getCause() != cause) cause = cause.getCause();
            log.warn("Portal {}: {}{}", path, exception, cause == exception ? "" : " (przyczyna: " + cause + ")");
            throw new Unavailable("Brak połączenia z portalem Grupy Muszkieterów. Spróbuj ponownie za chwilę");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new Unavailable("Przerwano zapytanie do portalu Grupy Muszkieterów");
        }
        if (response.statusCode() != 200) {
            // Nowe API opisuje błąd w JSON-ie ({"info":"Brak lub nieprawidłowy numer MEA (pole mea)"}).
            String info = info(response.body());
            log.warn("Portal {}: HTTP {}{}", path, response.statusCode(), info == null ? "" : " (" + info + ")");
            throw new Unavailable("Portal Grupy Muszkieterów odpowiedział błędem (HTTP " + response.statusCode()
                    + (info == null ? "" : ": " + info) + ")", response.statusCode());
        }
        return response.body();
    }

    private String info(byte[] body) {
        try {
            String info = json.readTree(new String(body, StandardCharsets.UTF_8)).path("info").asString("");
            return info.isBlank() ? null : info;
        } catch (RuntimeException exception) {
            return null;
        }
    }

    private static Instant parseStop(String stop) {
        try {
            return LocalDateTime.parse(stop, STOP_FORMAT).atZone(StoreTime.ZONE).toInstant();
        } catch (DateTimeParseException exception) {
            // Bez czytelnej daty wygaśnięcia zakładamy krótką ważność, żeby token odświeżył się przy kolejnym użyciu.
            return Instant.now().plus(Duration.ofMinutes(5));
        }
    }

    private static String form(Map<String, String> fields) {
        Map<String, String> ordered = new LinkedHashMap<>(fields);
        StringBuilder builder = new StringBuilder();
        for (Map.Entry<String, String> entry : ordered.entrySet()) {
            if (builder.length() > 0) {
                builder.append('&');
            }
            builder.append(URLEncoder.encode(entry.getKey(), StandardCharsets.UTF_8))
                    .append('=')
                    .append(URLEncoder.encode(entry.getValue(), StandardCharsets.UTF_8));
        }
        return builder.toString();
    }

    private static String md5(String input) {
        try {
            byte[] digest = MessageDigest.getInstance("MD5").digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder hex = new StringBuilder(digest.length * 2);
            for (byte b : digest) {
                hex.append(Character.forDigit((b >> 4) & 0xF, 16)).append(Character.forDigit(b & 0xF, 16));
            }
            return hex.toString();
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("Brak algorytmu MD5", exception);
        }
    }
}
