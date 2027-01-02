package com.intermanage.backend.collector.controller;

import java.nio.charset.StandardCharsets;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.collector.component.CollectorListPdf;
import com.intermanage.backend.collector.dto.CollectorListDetails;
import com.intermanage.backend.collector.dto.CollectorListResponse;
import com.intermanage.backend.collector.dto.CollectorProtocolRequest;
import com.intermanage.backend.collector.dto.CollectorTransferRequest;
import com.intermanage.backend.collector.entity.CollectorListOutput;
import com.intermanage.backend.collector.service.CollectorListService;
import com.intermanage.backend.collector.service.CollectorTransferService;
import com.intermanage.backend.common.component.ProtoFile;
import com.intermanage.backend.dataentry.service.DataEntryProtocolService;
import com.intermanage.backend.store.entity.ProtocolKind;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;

import jakarta.validation.Valid;

/** Dane z kolektorów: uprawnienie jak protokoły ({@code DATA_ENTRY}); to praca narzędziem, więc wystarcza podgląd. */
@RestController
@RequestMapping("/api/stores/{storeId}/collector-lists")
@PreAuthorize("hasAuthority('COLLECTOR_LISTS:VIEW') and " + Access.STORE)
public class CollectorListController {

    private static final MediaType XLSX = MediaType.parseMediaType(
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final CollectorListService service;
    private final CollectorTransferService transfers;

    public CollectorListController(CollectorListService service, CollectorTransferService transfers) {
        this.service = service;
        this.transfers = transfers;
    }

    /** Listy z ostatnich 24 godzin, a z {@code archived=true} archiwum (starsze). */
    @GetMapping
    public List<CollectorListResponse> list(@PathVariable UUID storeId,
            @RequestParam(defaultValue = "false") boolean archived) {
        return service.list(storeId, archived);
    }

    /** Listy czekające na wybór protokołu (licznik w menu). */
    @GetMapping("/count")
    public Map<String, Long> count(@PathVariable UUID storeId) {
        return Map.of("waiting", service.countWaiting(storeId));
    }

    /** Zawartość wybranych list razem. */
    @GetMapping("/details")
    public CollectorListDetails details(@PathVariable UUID storeId, @RequestParam List<UUID> ids) {
        return service.details(storeId, ids);
    }

    /** Plik protokołu z wybranych list; po zapisaniu go w folderze {@code .../saved}. */
    @PostMapping("/protocols/{kind}")
    public ResponseEntity<byte[]> protocol(@PathVariable UUID storeId, @PathVariable ProtocolKind kind,
            @Valid @RequestBody CollectorProtocolRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        ProtocolKind.requireNotTransfer(kind);
        DataEntryProtocolService.ProtocolFile file = service.protocol(storeId, kind, request.ids(),
                principal.getUsername());
        return file(file.content(), file.fileName(), MediaType.parseMediaType(ProtoFile.CONTENT_TYPE), false);
    }

    /** MM z wybranych list dla innego sklepu: od razu pliki i makro, a towar czeka tam na przeliczenie. */
    @PostMapping("/transfer")
    @PreAuthorize("hasAuthority('COLLECTOR_LISTS:VIEW') and hasAuthority('TRANSFERS:EDIT') and " + Access.STORE)
    public TransferNoteResponse transfer(@PathVariable UUID storeId,
            @Valid @RequestBody CollectorTransferRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return transfers.issue(storeId, request, principal);
    }

    @PostMapping("/protocols/{kind}/saved")
    public List<CollectorListResponse> saved(@PathVariable UUID storeId, @PathVariable ProtocolKind kind,
            @Valid @RequestBody CollectorProtocolRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.markSaved(storeId, CollectorListOutput.of(kind), request.ids(), request.fileName(),
                principal.getId());
    }

    /**
     * Zamówienie z wybranych list zapisane w folderze: plik powstaje jak zamówienie z wprowadzania danych
     * ({@code /data-entry/export/order}, ilości poprawione w oknie), a tu lista dostaje oznaczenie jak po protokole.
     */
    @PostMapping("/order/saved")
    public List<CollectorListResponse> orderSaved(@PathVariable UUID storeId,
            @Valid @RequestBody CollectorProtocolRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.markSaved(storeId, CollectorListOutput.ORDER, request.ids(), request.fileName(),
                principal.getId());
    }

    @DeleteMapping("/{listId}/protocols/{protocolId}")
    public List<CollectorListResponse> undoProtocol(@PathVariable UUID storeId, @PathVariable UUID listId,
            @PathVariable UUID protocolId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.undoProtocol(storeId, listId, protocolId, principal.getId());
    }

    @GetMapping("/export/xlsx")
    public ResponseEntity<byte[]> xlsx(@PathVariable UUID storeId, @RequestParam List<UUID> ids) {
        return file(service.xlsx(storeId, ids), "Lista z kolektora.xlsx", XLSX, false);
    }

    @GetMapping("/export/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable UUID storeId, @RequestParam List<UUID> ids,
            @RequestParam(required = false) List<CollectorListPdf.Column> columns,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return file(service.pdf(storeId, ids, principal.getUsername(), columns), "Lista z kolektora.pdf",
                MediaType.APPLICATION_PDF, true);
    }

    @DeleteMapping("/{listId}")
    public List<CollectorListResponse> remove(@PathVariable UUID storeId, @PathVariable UUID listId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.remove(storeId, listId, principal.getId());
    }

    @PostMapping("/{listId}/restore")
    public List<CollectorListResponse> restore(@PathVariable UUID storeId, @PathVariable UUID listId) {
        return service.restore(storeId, listId);
    }

    private static ResponseEntity<byte[]> file(byte[] content, String name, MediaType type, boolean inline) {
        ContentDisposition disposition = (inline ? ContentDisposition.inline() : ContentDisposition.attachment())
                .filename(name, StandardCharsets.UTF_8).build();
        return ResponseEntity.ok().header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString()).contentType(type)
                .body(content);
    }
}
