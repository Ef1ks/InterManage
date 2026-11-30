package com.intermanage.backend.collector.controller;

import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.collector.dto.CollectorLogResponse;
import com.intermanage.backend.collector.dto.StoreCollectorResponse;
import com.intermanage.backend.collector.entity.CollectorLog;
import com.intermanage.backend.collector.service.CollectorLogService;
import com.intermanage.backend.collector.service.StoreCollectorService;
import com.intermanage.backend.common.component.StoreTime;

/** Kolektory sklepu: kod parowania daje dostęp do kartoteki, więc lista i zmiany to {@code INVENTORY:EDIT}. */
@RestController
@RequestMapping("/api/stores/{storeId}/collectors")
@PreAuthorize("hasAuthority('INVENTORY:EDIT') and " + Access.STORE)
public class StoreCollectorController {

    private static final DateTimeFormatter FILE_TIME = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm");

    private final StoreCollectorService service;
    private final CollectorLogService logs;

    public StoreCollectorController(StoreCollectorService service, CollectorLogService logs) {
        this.service = service;
        this.logs = logs;
    }

    @GetMapping
    public List<StoreCollectorResponse> list(@PathVariable UUID storeId) {
        return service.list(storeId);
    }

    /** Nowy kolektor z kodem parowania, który jest w odpowiedzi tylko ten jeden raz. */
    @PostMapping
    public List<StoreCollectorResponse> add(@PathVariable UUID storeId, @RequestBody Map<String, String> body,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.add(storeId, body.get("name"), principal.getId());
    }

    @PostMapping("/{collectorId}/code")
    public List<StoreCollectorResponse> newCode(@PathVariable UUID storeId, @PathVariable UUID collectorId) {
        return service.newCode(storeId, collectorId);
    }

    @DeleteMapping("/{collectorId}")
    public List<StoreCollectorResponse> remove(@PathVariable UUID storeId, @PathVariable UUID collectorId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.remove(storeId, collectorId, principal.getId());
    }

    @PostMapping("/{collectorId}/restore")
    public List<StoreCollectorResponse> restore(@PathVariable UUID storeId, @PathVariable UUID collectorId) {
        return service.restore(storeId, collectorId);
    }

    /** Dzienniki wysłane z kolektora, od najnowszego. */
    @GetMapping("/{collectorId}/logs")
    public List<CollectorLogResponse> logs(@PathVariable UUID storeId, @PathVariable UUID collectorId) {
        return logs.list(storeId, collectorId);
    }

    @GetMapping("/{collectorId}/logs/{logId}")
    public ResponseEntity<String> log(@PathVariable UUID storeId, @PathVariable UUID collectorId,
            @PathVariable UUID logId) {
        CollectorLog log = logs.get(storeId, collectorId, logId);
        String name = "dziennik-kolektora-" + FILE_TIME.format(log.getUploadedAt().atZone(StoreTime.ZONE)) + ".txt";
        return ResponseEntity.ok()
                .contentType(new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment().filename(name).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .body(log.getContent());
    }
}
