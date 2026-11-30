package com.intermanage.backend.butcher.controller;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.butcher.dto.ButcherCardRequest;
import com.intermanage.backend.butcher.dto.ButcherCardResponse;
import com.intermanage.backend.butcher.dto.ButcherCardSummary;
import com.intermanage.backend.butcher.dto.RawBatchResponse;
import com.intermanage.backend.butcher.service.ButcherCardService;
import com.intermanage.backend.document.service.DocumentService;

import jakarta.validation.Valid;

/**
 * Karty HACCP rzeźni (rejestr produkcji wędlin z rozchodem surowca i przypraw z partiami), formularz do wydruku
 * i bieżące partie surowca.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/butcher")
public class ButcherController {

    private static final String STORE = " and @storeAccess.canAccess(authentication, #storeId)";
    private static final String VIEW = "hasAuthority('BUTCHER_PRODUCTION:VIEW')" + STORE;
    private static final String EDIT = "hasAuthority('BUTCHER_PRODUCTION:EDIT')" + STORE;

    private final ButcherCardService service;

    public ButcherController(ButcherCardService service) {
        this.service = service;
    }

    @GetMapping("/cards")
    @PreAuthorize(VIEW)
    public List<ButcherCardSummary> cards(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return service.list(storeId, from, to);
    }

    @GetMapping("/cards/{cardId}")
    @PreAuthorize(VIEW)
    public ButcherCardResponse card(@PathVariable UUID storeId, @PathVariable UUID cardId) {
        return service.get(storeId, cardId);
    }

    @PostMapping("/cards")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(EDIT)
    public ButcherCardResponse create(@PathVariable UUID storeId, @Valid @RequestBody ButcherCardRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @PutMapping("/cards/{cardId}")
    @PreAuthorize(EDIT)
    public ButcherCardResponse update(@PathVariable UUID storeId, @PathVariable UUID cardId,
            @Valid @RequestBody ButcherCardRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.update(storeId, cardId, request, principal.getId());
    }

    /** Usunięcie (znacznik); "Przywróć" to {@code POST …/{cardId}/restore}. */
    @DeleteMapping("/cards/{cardId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(EDIT)
    public void delete(@PathVariable UUID storeId, @PathVariable UUID cardId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.delete(storeId, cardId, principal.getId());
    }

    @PostMapping("/cards/{cardId}/restore")
    @PreAuthorize(EDIT)
    public ButcherCardResponse restore(@PathVariable UUID storeId, @PathVariable UUID cardId) {
        return service.restore(storeId, cardId);
    }

    @GetMapping("/cards/{cardId}/pdf")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> registerPdf(@PathVariable UUID storeId, @PathVariable UUID cardId) {
        return pdf(service.registerPdf(storeId, cardId));
    }

    @GetMapping("/cards/{cardId}/transfers/pdf")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> transfersPdf(@PathVariable UUID storeId, @PathVariable UUID cardId) {
        return pdf(service.transfersPdf(storeId, cardId));
    }

    @GetMapping("/form/pdf")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> formPdf(@PathVariable UUID storeId) {
        return pdf(new DocumentService.ExportFile("formularz-karty-haccp.pdf", "application/pdf",
                service.formPdf(storeId)));
    }

    @GetMapping("/batches")
    @PreAuthorize(VIEW)
    public List<RawBatchResponse> batches(@PathVariable UUID storeId) {
        return service.rawBatches(storeId);
    }

    private static ResponseEntity<byte[]> pdf(DocumentService.ExportFile file) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(file.content());
    }
}
