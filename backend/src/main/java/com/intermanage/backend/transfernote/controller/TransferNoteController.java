package com.intermanage.backend.transfernote.controller;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.transfernote.dto.TransferNoteRequests;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.dto.TransferNoteTargets;
import com.intermanage.backend.transfernote.dto.TransferSource;
import com.intermanage.backend.transfernote.service.TransferNoteService;
import com.intermanage.backend.transfernote.service.TransferSourceService;

import jakarta.validation.Valid;

/**
 * MM z asystenta AI. Robi ją osoba od wprowadzania danych albo od zamówień garmażu (dostawca wysyła zrealizowane
 * zamówienie), więc wystarcza jedna z tych kategorii.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/transfer-notes")
public class TransferNoteController {

    private static final String VIEW = "hasAnyAuthority('DATA_ENTRY:VIEW', 'DELI_ORDERS:VIEW') and " + Access.STORE;
    private static final String EDIT = "hasAnyAuthority('DATA_ENTRY:EDIT', 'DELI_ORDERS:EDIT') and " + Access.STORE;

    private final TransferNoteService service;
    private final TransferSourceService sources;

    public TransferNoteController(TransferNoteService service, TransferSourceService sources) {
        this.service = service;
        this.sources = sources;
    }

    /** MM, które można wycofać albo poprawić. */
    @GetMapping("/sources")
    @PreAuthorize(VIEW)
    public List<TransferSource> sources(@PathVariable UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return sources.list(storeId, principal);
    }

    @GetMapping("/sources/details")
    @PreAuthorize(VIEW)
    public TransferSource source(@PathVariable UUID storeId, @RequestParam(required = false) UUID noteId,
            @RequestParam(required = false) UUID documentId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return sources.details(storeId, noteId, documentId, principal);
    }

    @PostMapping("/corrections")
    @PreAuthorize(EDIT)
    public TransferNoteResponse correct(@PathVariable UUID storeId,
            @Valid @RequestBody TransferNoteRequests.Correct request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return sources.correct(storeId, request, principal);
    }

    @GetMapping("/targets")
    @PreAuthorize(VIEW)
    public TransferNoteTargets targets(@PathVariable UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.targets(storeId, principal);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    public TransferNoteResponse get(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.get(storeId, id);
    }

    @PutMapping("/{id}/target")
    @PreAuthorize(EDIT)
    public TransferNoteResponse target(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody TransferNoteRequests.ChangeTarget request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.target(storeId, id, request, principal);
    }

    @PostMapping("/{id}/lines")
    @PreAuthorize(EDIT)
    public TransferNoteResponse add(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody TransferNoteRequests.AddLines request) {
        return service.add(storeId, id, request.items());
    }

    @PutMapping("/{id}/lines/{lineId}")
    @PreAuthorize(EDIT)
    public TransferNoteResponse change(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID lineId,
            @Valid @RequestBody TransferNoteRequests.ChangeLine request) {
        return service.change(storeId, id, lineId, request);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(EDIT)
    public TransferNoteResponse approve(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody TransferNoteRequests.Approve request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.approve(storeId, id, request.copies(), principal);
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize(EDIT)
    public TransferNoteResponse retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.retry(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(EDIT)
    public TransferNoteResponse cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(EDIT)
    public TransferNoteResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }

    /** PDF do druku, plik protokołu, Excel albo XML do wczytania w drugim sklepie. */
    @GetMapping("/{id}/export/{format}")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> export(@PathVariable UUID storeId, @PathVariable UUID id,
            @PathVariable String format) {
        TransferNoteService.ExportFile file = service.export(storeId, id, format);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(file.content());
    }
}
