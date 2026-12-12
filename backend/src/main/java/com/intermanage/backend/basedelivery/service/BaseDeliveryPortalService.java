package com.intermanage.backend.basedelivery.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.service.StoreAgentFeatureService;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryResponse;
import com.intermanage.backend.basedelivery.dto.BasePortalDocument;
import com.intermanage.backend.basedelivery.entity.BasePortalFetch;
import com.intermanage.backend.basedelivery.repository.BasePortalFetchRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.mea.component.MurphysoftClient;
import com.intermanage.backend.mea.service.MeaService;

import tools.jackson.databind.JsonNode;

/**
 * Dokumenty dostaw z bazy prosto z portalu Grupy Muszkieterów (jak „Pobierz BL” w eMEA): lista z ostatnich dni
 * ({@code /documentbl/}) i pobranie bonu ({@code /documentbl/document/}). Logowanie kluczem API sklepu z modułu MEA.
 * Bez transakcji: zapytania do portalu idą przed zapisem, a sam zapis robi {@link BaseDeliveryService#importSheet}.
 */
@Service
public class BaseDeliveryPortalService {

    private static final Logger log = LoggerFactory.getLogger(BaseDeliveryPortalService.class);

    /** Najwięcej dni wstecz, o które pytamy portal. */
    public static final int MAX_DAYS = 60;
    /** Zadanie w tle bierze bony z dziś i dwóch poprzednich dni (starsze sklep już wprowadził albo wgra ręcznie). */
    public static final int AUTO_DAYS = 2;
    /** Nieudane pobranie w tle ponawia się po tej przerwie, najwyżej {@link #MAX_ATTEMPTS} razy. */
    static final Duration RETRY_AFTER = Duration.ofMinutes(30);
    static final int MAX_ATTEMPTS = 5;
    /** Dopisek w nazwie pliku bonu pobranego w tle (widać go na liście wgranych). */
    public static final String AUTO_FILE_NAME = " (portal, w tle)";

    private final MeaService mea;
    private final MurphysoftClient client;
    private final BaseDeliveryService deliveries;
    private final BasePortalFetchRepository fetches;
    private final LiveEvents live;
    private final StoreAgentFeatureService features;
    private final ApplicationEventPublisher events;

    public BaseDeliveryPortalService(MeaService mea, MurphysoftClient client, BaseDeliveryService deliveries,
            BasePortalFetchRepository fetches, LiveEvents live, StoreAgentFeatureService features,
            ApplicationEventPublisher events) {
        this.mea = mea;
        this.client = client;
        this.deliveries = deliveries;
        this.fetches = fetches;
        this.live = live;
        this.features = features;
        this.events = events;
    }

    private record Entry(String number, LocalDate date) {
    }

    /** Bony z ostatnich {@code days} dni (0 = dziś), od najnowszego, z oznaczeniem już wgranych. */
    public List<BasePortalDocument> list(UUID storeId, int days) {
        if (days < 0 || days > MAX_DAYS) {
            throw ApiException.badRequest("Podaj od 0 do " + MAX_DAYS + " dni");
        }
        JsonNode body = portal(() -> {
            MeaService.Session session = mea.session(storeId);
            return client.blList(session.shopId(), session.token(), days);
        });
        List<Entry> entries = entries(body);
        Set<String> loaded = deliveries.loadedNumbers(storeId, entries.stream().map(Entry::number).toList());
        return entries.stream()
                .map(entry -> new BasePortalDocument(entry.number(), entry.date(), loaded.contains(entry.number())))
                .toList();
    }

    /** Bony z listy portalu bez powtórzeń, od najnowszego. */
    private static List<Entry> entries(JsonNode body) {
        List<Entry> entries = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (JsonNode node : body.path("documents")) {
            String number = node.path("name").asString("").strip();
            if (!number.isEmpty() && seen.add(number)) {
                entries.add(new Entry(number, date(node.path("date").asString(""))));
            }
        }
        entries.sort(Comparator.comparing(Entry::date, Comparator.nullsLast(Comparator.reverseOrder()))
                .thenComparing(Entry::number, Comparator.reverseOrder()));
        return entries;
    }

    /**
     * Pobieranie w tle: bony z ostatnich {@link #AUTO_DAYS} dni, których sklep nie ma, zapisuje bez osoby
     * ({@link BaseDeliveryService#importAutomatically}) i ogłasza na żywo ({@code base-delivery}, {@code fetched}),
     * żeby pracownik dostał powiadomienie i tylko go wczytał. Każdy bon pobiera się raz: wgrany wcześniej (z pliku albo
     * z portalu przez osobę) jest tylko odnotowany, a nieudany ponawia się po {@link #RETRY_AFTER}, najwyżej
     * {@link #MAX_ATTEMPTS} razy. Niedostępny portal przerywa przebieg sklepu. Zwraca liczbę pobranych bonów.
     */
    public int fetchNew(UUID storeId) {
        MeaService.Session session = mea.session(storeId);
        List<Entry> entries = entries(client.blList(session.shopId(), session.token(), AUTO_DAYS)).reversed();
        if (entries.isEmpty()) {
            return 0;
        }
        // Od najstarszego: tak pracownik dostaje powiadomienia w kolejności dostaw.
        List<String> numbers = entries.stream().map(Entry::number).toList();
        Set<String> loaded = deliveries.loadedNumbers(storeId, numbers);
        Map<String, BasePortalFetch> known = new HashMap<>();
        fetches.findByStoreIdAndNumberIn(storeId, numbers).forEach(fetch -> known.put(fetch.getNumber(), fetch));
        Instant retryBefore = Instant.now().minus(RETRY_AFTER);
        // Automat bierze tylko bony pobrane, gdy był włączony: po włączeniu nie wprowadza starszych.
        boolean auto = features.isOn(storeId, AgentFeature.BASE_DELIVERY_MACRO);
        int fetched = 0;
        for (Entry entry : entries) {
            BasePortalFetch fetch = known.get(entry.number());
            if (fetch == null) {
                fetch = new BasePortalFetch(storeId, entry.number(), entry.date());
            } else if (fetch.getFetchedAt() != null || fetch.getAttempts() >= MAX_ATTEMPTS
                    || (fetch.getLastAttemptAt() != null && fetch.getLastAttemptAt().isAfter(retryBefore))) {
                continue;
            }
            if (loaded.contains(entry.number())) {
                fetch.alreadyLoaded();
                fetches.save(fetch);
                continue;
            }
            try {
                JsonNode body = client.blDocument(session.shopId(), session.token(), entry.number());
                BaseDeliveryResponse delivery = deliveries.importAutomatically(storeId, sheet(body.path("products")),
                        entry.number() + AUTO_FILE_NAME);
                fetch.fetched(delivery.id());
                if (auto) {
                    fetch.queueAutoRun();
                }
                fetches.save(fetch);
                fetched++;
                live.publish(storeId, "base-delivery", Map.of(
                        "action", "fetched",
                        "id", delivery.id().toString(),
                        "number", delivery.number(),
                        "deliveryDate", delivery.deliveryDate().toString(),
                        "lines", delivery.lines().size(),
                        "carriers", delivery.carriers().size()));
            } catch (MurphysoftClient.Unavailable exception) {
                fetch.failed(exception.getMessage());
                fetches.save(fetch);
                log.warn("Bon z bazy {} sklepu {}: portal niedostępny: {}", entry.number(), storeId,
                        exception.getMessage());
                break;
            } catch (RuntimeException exception) {
                fetch.failed(exception.getMessage());
                fetches.save(fetch);
                log.warn("Bon z bazy {} sklepu {} nie został pobrany w tle: {}", entry.number(), storeId,
                        exception.getMessage());
            }
        }
        if (auto && fetched > 0) {
            events.publishEvent(new BaseDeliveryRunService.AutoQueued(storeId));
        }
        return fetched;
    }

    /** Pobranie bonu z portalu i zapis jak wgranego pliku (ten sam bon ponownie zastępuje poprzedni). */
    public BaseDeliveryResponse download(UUID storeId, String number, UUID userId) {
        if (!number.matches("[0-9A-Za-z_-]{1,40}")) {
            throw ApiException.badRequest("Nieprawidłowy numer dokumentu");
        }
        JsonNode body = portal(() -> {
            MeaService.Session session = mea.session(storeId);
            return client.blDocument(session.shopId(), session.token(), number);
        });
        return deliveries.importSheet(storeId, sheet(body.path("products")), number + " (portal)", userId);
    }

    /**
     * Linie z portalu jako arkusz dla {@code BaseDeliveryParser}: nagłówek z kluczy linii (w kolejności pierwszego
     * wystąpienia), pod nim wartości. {@code products} to obiekt id → linia (albo tablica linii).
     */
    public static List<List<String>> sheet(JsonNode products) {
        List<JsonNode> lines = new ArrayList<>();
        Set<String> keys = new LinkedHashSet<>();
        for (JsonNode line : products) {
            if (line.isObject()) {
                lines.add(line);
                for (Map.Entry<String, JsonNode> field : line.properties()) {
                    keys.add(field.getKey());
                }
            }
        }
        if (lines.isEmpty()) {
            throw ApiException.badRequest("Dokument z portalu nie ma żadnej linii");
        }
        List<String> header = List.copyOf(keys);
        List<List<String>> sheet = new ArrayList<>(lines.size() + 1);
        sheet.add(header);
        for (JsonNode line : lines) {
            List<String> row = new ArrayList<>(header.size());
            for (String key : header) {
                JsonNode value = line.path(key);
                row.add(value.isNull() || value.isMissingNode() ? "" : value.asString(""));
            }
            sheet.add(row);
        }
        return sheet;
    }

    private static JsonNode portal(java.util.function.Supplier<JsonNode> call) {
        try {
            return call.get();
        } catch (MurphysoftClient.Unavailable exception) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, exception.getMessage());
        }
    }

    private static LocalDate date(String value) {
        try {
            return value == null || value.isBlank() ? null : LocalDate.parse(value.strip().substring(0, 10));
        } catch (DateTimeParseException | IndexOutOfBoundsException exception) {
            return null;
        }
    }
}
