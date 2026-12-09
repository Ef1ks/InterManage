package com.intermanage.backend.shelf.controller;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.collector.service.StoreCollectorService;
import com.intermanage.backend.collector.service.StoreCollectorService.CollectorContext;
import com.intermanage.backend.shelf.service.ShelfCollectorService;

/**
 * Daty ważności na kolektorze (klucz kolektora jak reszta {@code /api/collector}, odpowiedzi tekstem):
 *
 * <pre>
 * GET  /api/collector/shelf/status  → enabled=1|0, rounds=N
 * GET  /api/collector/shelf/data    → reguły, otwarte partie i obchody (wiersze z tabulatorami); nagłówek
 *                                     X-Shelf-Version = wersja danych (jak shelfv w /api/collector/status)
 * GET  /api/collector/shelf/rounds/{id} → lista obchodu po trasie
 * POST /api/collector/shelf/rounds/{id}/finished
 * POST /api/collector/shelf/actions lines (formularz) → accepted=N, skipped=M
 * </pre>
 */
@RestController
@RequestMapping("/api/collector/shelf")
public class ShelfCollectorController {

    private static final String BEARER = "Bearer ";
    private static final String VERSION_HEADER = "X-Collector-Version";
    private static final MediaType TEXT = new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8);

    private final StoreCollectorService collectors;
    private final ShelfCollectorService service;

    public ShelfCollectorController(StoreCollectorService collectors, ShelfCollectorService service) {
        this.collectors = collectors;
        this.service = service;
    }

    @GetMapping("/status")
    public ResponseEntity<String> status(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String version) {
        CollectorContext collector = collector(authorization, version);
        boolean enabled = service.enabled(collector);
        return text("enabled=" + (enabled ? "1" : "0") + "\nrounds=" + service.waitingRounds(collector) + "\n");
    }

    @GetMapping("/data")
    public ResponseEntity<String> data(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String version) {
        String data = service.data(collector(authorization, version));
        return ResponseEntity.ok().contentType(TEXT).header(HttpHeaders.CACHE_CONTROL, "no-store")
                .header("X-Shelf-Version", ShelfCollectorService.version(data)).body(data);
    }

    @GetMapping("/rounds/{id}")
    public ResponseEntity<String> round(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String version, @PathVariable UUID id) {
        return text(service.round(collector(authorization, version), id));
    }

    @PostMapping("/rounds/{id}/finished")
    public ResponseEntity<String> finished(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String version, @PathVariable UUID id) {
        service.finished(collector(authorization, version), id);
        return text("ok=1\n");
    }

    @PostMapping("/actions")
    public ResponseEntity<String> actions(
            @RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @RequestHeader(value = VERSION_HEADER, required = false) String version, @RequestParam String lines) {
        ShelfCollectorService.Result result = service.actions(collector(authorization, version), lines);
        return text("accepted=" + result.accepted() + "\nskipped=" + result.skipped() + "\n");
    }

    private CollectorContext collector(String authorization, String version) {
        return collectors.authenticate(authorization != null && authorization.startsWith(BEARER)
                ? authorization.substring(BEARER.length()) : null, version);
    }

    private static ResponseEntity<String> text(String body) {
        return ResponseEntity.ok().contentType(TEXT).header(HttpHeaders.CACHE_CONTROL, "no-store").body(body);
    }
}
