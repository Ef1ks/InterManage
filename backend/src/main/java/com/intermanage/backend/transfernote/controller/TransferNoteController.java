package com.intermanage.backend.transfernote.controller;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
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
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.transfernote.dto.IncomingTransferNotes;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferNoteRequests;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.dto.TransferNoteTargets;
import com.intermanage.backend.transfernote.dto.TransferSource;
import com.intermanage.backend.transfernote.service.TransferNoteService;
import com.intermanage.backend.transfernote.service.TransferReceiptService;
import com.intermanage.backend.transfernote.service.TransferReportService;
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
    /** Przyjęcie towaru: też osoba od Dokumentów. Czy chodzi o przyjęcie, sprawdza {@code requireAccess}. */
    private static final String RECEIVE_VIEW =
            "hasAnyAuthority('DATA_ENTRY:VIEW', 'DELI_ORDERS:VIEW', 'DOCUMENTS:VIEW') and " + Access.STORE;
    private static final String RECEIVE_EDIT =
            "hasAnyAuthority('DATA_ENTRY:EDIT', 'DELI_ORDERS:EDIT', 'DOCUMENTS:EDIT') and " + Access.STORE;
    private static final String REPORT = "hasAuthority('DOCUMENTS:VIEW') and " + Access.STORE;

    private final TransferNoteService service;
    private final TransferSourceService sources;
    private final TransferReceiptService receipts;
    private final TransferReportService reports;

    public TransferNoteController(TransferNoteService service, TransferSourceService sources,
            TransferReceiptService receipts, TransferReportService reports) {
        this.service = service;
        this.sources = sources;
        this.receipts = receipts;
        this.reports = reports;
    }

    // --- przyjęcie z innego sklepu ---

    @GetMapping("/incoming")
    @PreAuthorize(RECEIVE_VIEW)
    public IncomingTransferNotes incoming(@PathVariable UUID storeId) {
        return receipts.incoming(storeId);
    }

    /** Ile MM czeka na przyjęcie (licznik w menu). */
    @GetMapping("/incoming/count")
    @PreAuthorize(RECEIVE_VIEW)
    public int incomingCount(@PathVariable UUID storeId) {
        return receipts.waitingCount(storeId);
    }

    /** Jedna MM z tym, co wydano i co przyjęto. */
    @GetMapping("/movement")
    @PreAuthorize(RECEIVE_VIEW)
    public TransferMovement movement(@PathVariable UUID storeId, @RequestParam(required = false) UUID noteId,
            @RequestParam(required = false) UUID documentId, @RequestParam(required = false) UUID receiptId) {
        return receipts.movement(storeId, noteId, documentId, receiptId);
    }

    /** „Przyjmij MM”: szkic przyjęcia z tym, co zostało do przyjęcia. */
    @PostMapping("/receipts")
    @PreAuthorize(RECEIVE_EDIT)
    public TransferNoteResponse receive(@PathVariable UUID storeId,
            @Valid @RequestBody TransferNoteRequests.Source request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return receipts.open(storeId, request.noteId(), request.documentId(), principal.getId());
    }

    /** Łączy szkic przyjęcia z czekającą MM; bez id odłącza. */
    @PutMapping("/{id}/source")
    @PreAuthorize(RECEIVE_EDIT)
    public TransferNoteResponse source(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody TransferNoteRequests.Source request) {
        return receipts.link(storeId, id, request.noteId(), request.documentId());
    }

    // --- raport ---

    /** MM wydane i przyjęte przez sklep w okresie, z różnicami. */
    @GetMapping("/report")
    @PreAuthorize(REPORT)
    public List<TransferMovement> report(@PathVariable UUID storeId, @RequestParam LocalDate from,
            @RequestParam LocalDate to) {
        return reports.report(storeId, from, to);
    }

    @GetMapping("/report/unresolved-count")
    @PreAuthorize(REPORT)
    public long unresolved(@PathVariable UUID storeId) {
        return reports.unresolvedCount(storeId);
    }

    @GetMapping("/report/pdf")
    @PreAuthorize(REPORT)
    public ResponseEntity<byte[]> reportPdf(@PathVariable UUID storeId, @RequestParam LocalDate from,
            @RequestParam LocalDate to, @RequestParam(required = false) TransferReportService.Direction direction,
            @RequestParam(defaultValue = "false") boolean differences) {
        return pdf(reports.print(storeId, from, to, direction, differences));
    }

    @GetMapping("/movement/pdf")
    @PreAuthorize(RECEIVE_VIEW)
    public ResponseEntity<byte[]> movementPdf(@PathVariable UUID storeId, @RequestParam(required = false) UUID noteId,
            @RequestParam(required = false) UUID documentId, @RequestParam(required = false) UUID receiptId) {
        return pdf(reports.print(storeId, noteId, documentId, receiptId));
    }

    private static ResponseEntity<byte[]> pdf(TransferReportService.ExportFile file) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(file.content());
    }

    /** „Wyjaśnione” przy różnicy, z opisem. */
    @PostMapping("/explanations")
    @PreAuthorize(RECEIVE_EDIT)
    public TransferMovement explain(@PathVariable UUID storeId,
            @Valid @RequestBody TransferNoteRequests.Explain request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return reports.explain(storeId, request.noteId(), request.documentId(), request.receiptId(),
                request.description(), principal.getId());
    }

    @DeleteMapping("/explanations")
    @PreAuthorize(RECEIVE_EDIT)
    public TransferMovement unexplain(@PathVariable UUID storeId, @RequestParam(required = false) UUID noteId,
            @RequestParam(required = false) UUID documentId, @RequestParam(required = false) UUID receiptId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return reports.unexplain(storeId, noteId, documentId, receiptId, principal.getId());
    }

    // --- wycofanie i poprawa ---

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
    @PreAuthorize(RECEIVE_VIEW)
    public TransferNoteTargets targets(@PathVariable UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.targets(storeId, principal);
    }

    @GetMapping("/{id}")
    @PreAuthorize(RECEIVE_VIEW)
    public TransferNoteResponse get(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.requireAccess(storeId, id, principal, "VIEW");
        return service.get(storeId, id);
    }

    @PutMapping("/{id}/target")
    @PreAuthorize(RECEIVE_EDIT)
    public TransferNoteResponse target(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody TransferNoteRequests.ChangeTarget request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.requireAccess(storeId, id, principal, "EDIT");
        return service.target(storeId, id, request, principal);
    }

    @PostMapping("/{id}/lines")
    @PreAuthorize(RECEIVE_EDIT)
    public TransferNoteResponse add(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody TransferNoteRequests.AddLines request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.requireAccess(storeId, id, principal, "EDIT");
        return service.add(storeId, id, request.items());
    }

    @PutMapping("/{id}/lines/{lineId}")
    @PreAuthorize(RECEIVE_EDIT)
    public TransferNoteResponse change(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID lineId,
            @Valid @RequestBody TransferNoteRequests.ChangeLine request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.requireAccess(storeId, id, principal, "EDIT");
        return service.change(storeId, id, lineId, request);
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(RECEIVE_EDIT)
    public TransferNoteResponse approve(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody TransferNoteRequests.Approve request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.requireAccess(storeId, id, principal, "EDIT");
        return service.approve(storeId, id, request.copies(), principal);
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize(RECEIVE_EDIT)
    public TransferNoteResponse retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.requireAccess(storeId, id, principal, "EDIT");
        return service.retry(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(RECEIVE_EDIT)
    public TransferNoteResponse cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.requireAccess(storeId, id, principal, "EDIT");
        return service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(RECEIVE_EDIT)
    public TransferNoteResponse restore(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.requireAccess(storeId, id, principal, "EDIT");
        return service.restore(storeId, id);
    }

    /** PDF do druku, plik protokołu, Excel albo XML do wczytania w drugim sklepie. */
    @GetMapping("/{id}/export/{format}")
    @PreAuthorize(RECEIVE_VIEW)
    public ResponseEntity<byte[]> export(@PathVariable UUID storeId, @PathVariable UUID id,
            @PathVariable String format, @AuthenticationPrincipal AppUserPrincipal principal) {
        service.requireAccess(storeId, id, principal, "VIEW");
        TransferNoteService.ExportFile file = service.export(storeId, id, format);
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(file.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .body(file.content());
    }
}
