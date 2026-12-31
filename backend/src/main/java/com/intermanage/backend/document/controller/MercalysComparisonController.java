package com.intermanage.backend.document.controller;

import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.document.dto.MercalysComparisonRequest;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.document.service.MercalysComparisonService;

import jakarta.validation.Valid;

/**
 * Porównanie raportów Wejścia/Wyjścia z Mercalys z dokumentami w aplikacji, jeden Excel dla wszystkich sklepów z
 * plików. Niczego nie zapisuje; prawo do każdego sklepu z plików sprawdza serwis.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/documents/mercalys-comparison")
public class MercalysComparisonController {

    private final MercalysComparisonService comparison;

    public MercalysComparisonController(MercalysComparisonService comparison) {
        this.comparison = comparison;
    }

    @PostMapping
    @PreAuthorize("hasAuthority('DOCUMENTS:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public ResponseEntity<byte[]> compare(@PathVariable UUID storeId,
            @Valid @RequestBody MercalysComparisonRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        DocumentService.ExportFile file = comparison.compare(storeId, request.uploadIds(), principal);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }
}
