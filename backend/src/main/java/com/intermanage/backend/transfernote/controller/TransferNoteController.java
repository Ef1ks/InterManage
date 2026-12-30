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
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.transfernote.dto.IncomingTransferNotes;
import com.intermanage.backend.transfernote.dto.TransferBoard;
import com.intermanage.backend.transfernote.dto.TransferCount;
import com.intermanage.backend.transfernote.dto.TransferManual;
import com.intermanage.backend.transfernote.dto.TransferMovement;
import com.intermanage.backend.transfernote.dto.TransferNoteRequests;
import com.intermanage.backend.transfernote.dto.TransferNoteResponse;
import com.intermanage.backend.transfernote.dto.TransferNoteTargets;
import com.intermanage.backend.transfernote.dto.TransferSource;
import com.intermanage.backend.transfernote.service.TransferBoardService;
import com.intermanage.backend.transfernote.service.TransferCountService;
import com.intermanage.backend.transfernote.service.TransferDifferenceService;
import com.intermanage.backend.transfernote.service.TransferIssueService;
import com.intermanage.backend.transfernote.service.TransferManualService;
import com.intermanage.backend.transfernote.service.TransferNoteService;
import com.intermanage.backend.transfernote.service.TransferPairService;
import com.intermanage.backend.transfernote.service.TransferReportService;
import com.intermanage.backend.transfernote.service.TransferSourceService;
import com.intermanage.backend.transfernote.service.TransferUnassignedService;

import jakarta.validation.Valid;

/**
 * MM między sklepami ({@code TRANSFERS}): podgląd to liczenie towaru w „Przyjęciu MM”, edycja tworzy MM, przyjmuje je na
 * komputerze i poprawia różnice.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/transfer-notes")
public class TransferNoteController {

    private static final String VIEW = "hasAuthority('TRANSFERS:VIEW') and " + Access.STORE;
    private static final String EDIT = "hasAuthority('TRANSFERS:EDIT') and " + Access.STORE;

    private static final String EXPLAIN = "Różnicę bez poprawki zamknąć";
    private static final String DISMISS = "MM usunąć z listy i przywrócić";
    private static final String IN_STORE = "MM bez drugiego sklepu zamknąć";
    private static final String ENTER = "MM wprowadzoną ręcznie potwierdzić";

    private final TransferNoteService service;
    private final TransferIssueService issues;
    private final TransferBoardService boards;
    private final TransferCountService counts;
    private final TransferDifferenceService differences;
    private final TransferSourceService sources;
    private final TransferReportService reports;
    private final TransferManualService manual;
    private final TransferUnassignedService unassigned;
    private final TransferPairService pairs;

    public TransferNoteController(TransferNoteService service, TransferIssueService issues,
            TransferBoardService boards, TransferCountService counts, TransferDifferenceService differences,
            TransferSourceService sources, TransferReportService reports, TransferManualService manual,
            TransferUnassignedService unassigned, TransferPairService pairs) {
        this.service = service;
        this.issues = issues;
        this.boards = boards;
        this.counts = counts;
        this.differences = differences;
        this.sources = sources;
        this.reports = reports;
        this.manual = manual;
        this.unassigned = unassigned;
        this.pairs = pairs;
    }

    // --- panel ---

    /** MM przychodzące i wydane oraz niedokończone szkice. */
    @GetMapping("/board")
    @PreAuthorize(VIEW)
    public TransferBoard board(@PathVariable UUID storeId) {
        return boards.board(storeId);
    }

    /** Liczniki w menu. */
    @GetMapping("/board/counts")
    @PreAuthorize(VIEW)
    public TransferBoard.Counts boardCounts(@PathVariable UUID storeId) {
        return boards.counts(storeId);
    }

    /** Jedna MM z tym, co wydano i co przyjęto. */
    @GetMapping("/movement")
    @PreAuthorize(VIEW)
    public TransferMovement movement(@PathVariable UUID storeId, @RequestParam(required = false) UUID noteId,
            @RequestParam(required = false) UUID documentId, @RequestParam(required = false) UUID receiptId) {
        return boards.movement(storeId, noteId, documentId, receiptId);
    }

    /** Gotowa MM dla wskazanego sklepu: pliki, makro i od razu do przeliczenia w drugim sklepie. */
    @PostMapping("/issue")
    @PreAuthorize(EDIT)
    public TransferNoteResponse issue(@PathVariable UUID storeId,
            @Valid @RequestBody TransferNoteRequests.Issue request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return issues.issue(storeId, request, principal);
    }

    // --- „Przyjęcie MM” ---

    /** MM do przeliczenia w tym sklepie. */
    @GetMapping("/counts")
    @PreAuthorize(VIEW)
    public List<TransferCount.Task> tasks(@PathVariable UUID storeId) {
        return counts.tasks(storeId);
    }

    @GetMapping("/counts/sheet")
    @PreAuthorize(VIEW)
    public TransferCount.Sheet sheet(@PathVariable UUID storeId, @RequestParam(required = false) UUID noteId,
            @RequestParam(required = false) UUID documentId) {
        return counts.sheet(storeId, noteId, documentId);
    }

    /** Magazynier zatwierdza, ile naprawdę przyszło; wystarcza podgląd, bo do Mercalys wprowadza to osoba z edycją MM. */
    @PostMapping("/counts")
    @PreAuthorize(VIEW)
    public TransferCount.Result count(@PathVariable UUID storeId, @Valid @RequestBody TransferCount.Submit request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return counts.submit(storeId, request, principal);
    }

    // --- różnice ---

    /** „Wprowadź poprawki”: szkic MM z samymi różnicami. */
    @PostMapping("/differences")
    @PreAuthorize(EDIT)
    public TransferNoteResponse differences(@PathVariable UUID storeId,
            @Valid @RequestBody TransferNoteRequests.Source request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return differences.open(storeId, request.noteId(), request.documentId(), principal.getId());
    }

    /** „Nie zgadzam się”: towar do ponownego przeliczenia. */
    @PostMapping("/disputes")
    @PreAuthorize(EDIT)
    public TransferMovement dispute(@PathVariable UUID storeId,
            @Valid @RequestBody TransferNoteRequests.Dispute request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return differences.dispute(storeId, request.noteId(), request.documentId(), request.description(),
                principal.getId());
    }

    // --- starsze wersje aplikacji mobilnej ---

    @GetMapping("/incoming")
    @PreAuthorize(VIEW)
    public IncomingTransferNotes incoming(@PathVariable UUID storeId) {
        return boards.incoming(storeId);
    }

    @GetMapping("/incoming/count")
    @PreAuthorize(VIEW)
    public int incomingCount(@PathVariable UUID storeId) {
        return boards.counts(storeId).toCount();
    }

    /** Dawne „Przyjmij MM” bez liczenia. */
    @PostMapping("/receipts")
    @PreAuthorize(VIEW)
    public TransferNoteResponse receive(@PathVariable UUID storeId) {
        throw ApiException.conflict("Towar z MM trzeba teraz najpierw przeliczyć. Zaktualizuj aplikację i otwórz "
                + "„Przyjęcie MM”");
    }

    // --- raport ---

    /**
     * MM wydane i przyjęte przez sklep w okresie, z różnicami. {@code allStatuses} wysyła aplikacja, która zna wszystkie
     * stany MM; bez niego pyta stary telefon.
     */
    @GetMapping("/report")
    @PreAuthorize(VIEW)
    public List<TransferMovement> report(@PathVariable UUID storeId, @RequestParam LocalDate from,
            @RequestParam LocalDate to, @RequestParam(defaultValue = "false") boolean allStatuses) {
        return allStatuses ? reports.report(storeId, from, to) : reports.reportForOldPhones(storeId, from, to);
    }

    @GetMapping("/report/unresolved-count")
    @PreAuthorize(VIEW)
    public long unresolved(@PathVariable UUID storeId) {
        return reports.unresolvedCount(storeId);
    }

    @GetMapping("/report/pdf")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> reportPdf(@PathVariable UUID storeId, @RequestParam LocalDate from,
            @RequestParam LocalDate to, @RequestParam(required = false) TransferReportService.Direction direction,
            @RequestParam(defaultValue = "false") boolean differences) {
        return pdf(reports.print(storeId, from, to, direction, differences));
    }

    @GetMapping("/movement/pdf")
    @PreAuthorize(VIEW)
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

    /** Zamknięcie MM bez poprawki albo bez makra omija kontrolę ilości, więc decyduje o tym kierownik. */
    private static void requireManager(AppUserPrincipal principal, String what) {
        if (!principal.administers()) {
            throw ApiException.forbidden(what + " może tylko Aderon sklepu albo właściciel");
        }
    }

    // --- „Wprowadzone ręcznie” ---

    /** Przyjęcia z raportu, którymi czekająca MM mogła już wejść do Mercalys. */
    @GetMapping("/confirmations/documents")
    @PreAuthorize(EDIT)
    public List<TransferManual.ReceiptDocument> confirmationDocuments(@PathVariable UUID storeId,
            @RequestParam(required = false) UUID noteId, @RequestParam(required = false) UUID documentId) {
        return manual.candidates(storeId, noteId, documentId);
    }

    /** MM, która jest już w Mercalys: przyjęcie bez liczenia i bez makra. */
    @PostMapping("/confirmations")
    @PreAuthorize(EDIT)
    public TransferMovement confirm(@PathVariable UUID storeId,
            @Valid @RequestBody TransferNoteRequests.Confirm request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        requireManager(principal, ENTER);
        return manual.confirm(storeId, request, principal.getId());
    }

    /** „Usuń z listy”: MM, której ten sklep nie musi już liczyć. */
    @PostMapping("/dismissals")
    @PreAuthorize(EDIT)
    public TransferMovement dismissMovement(@PathVariable UUID storeId,
            @Valid @RequestBody TransferNoteRequests.Source request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        requireManager(principal, DISMISS);
        return manual.dismiss(storeId, request.noteId(), request.documentId(), true, principal.getId());
    }

    @DeleteMapping("/dismissals")
    @PreAuthorize(EDIT)
    public TransferMovement restoreMovement(@PathVariable UUID storeId, @RequestParam(required = false) UUID noteId,
            @RequestParam(required = false) UUID documentId, @AuthenticationPrincipal AppUserPrincipal principal) {
        requireManager(principal, DISMISS);
        return manual.dismiss(storeId, noteId, documentId, false, principal.getId());
    }

    @PostMapping("/{id}/entered")
    @PreAuthorize(EDIT)
    public TransferNoteResponse enter(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        requireManager(principal, ENTER);
        return manual.enter(storeId, id, principal);
    }

    @DeleteMapping("/{id}/entered")
    @PreAuthorize(EDIT)
    public TransferNoteResponse undoEntered(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        requireManager(principal, ENTER);
        return manual.undo(storeId, id, principal.getId());
    }

    // --- wystawione prosto w Mercalys ---

    /** Wydania i przyjęcia z raportu bez wskazanego sklepu. */
    @GetMapping("/unassigned")
    @PreAuthorize(VIEW)
    public TransferManual.Unassigned unassigned(@PathVariable UUID storeId) {
        return unassigned.list(storeId);
    }

    @PostMapping("/unassigned/{documentId}/store")
    @PreAuthorize(EDIT)
    public void assignStore(@PathVariable UUID storeId, @PathVariable UUID documentId,
            @Valid @RequestBody TransferNoteRequests.AssignStore request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        unassigned.assign(storeId, documentId, request.storeId(), principal.getId());
    }

    @DeleteMapping("/unassigned/{documentId}/store")
    @PreAuthorize(EDIT)
    public void unassignStore(@PathVariable UUID storeId, @PathVariable UUID documentId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        unassigned.unassign(storeId, documentId, principal.getId());
    }

    /** Sklep, od którego przyszedł towar przyjęty prosto w Mercalys. */
    @PostMapping("/unassigned/{documentId}/sender")
    @PreAuthorize(EDIT)
    public TransferMovement assignSender(@PathVariable UUID storeId, @PathVariable UUID documentId,
            @Valid @RequestBody TransferNoteRequests.AssignStore request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return unassigned.assignReceipt(storeId, documentId, request.storeId(), principal.getId());
    }

    @DeleteMapping("/unassigned/{documentId}/sender")
    @PreAuthorize(EDIT)
    public void unassignSender(@PathVariable UUID storeId, @PathVariable UUID documentId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        unassigned.unassignReceipt(storeId, documentId, principal.getId());
    }

    /** „Ruch wewnątrz sklepu”: bez drugiego sklepu, więc decyduje kierownik i pisze, co to było. */
    @PostMapping("/unassigned/{documentId}/dismissal")
    @PreAuthorize(EDIT)
    public void dismiss(@PathVariable UUID storeId, @PathVariable UUID documentId,
            @Valid @RequestBody TransferNoteRequests.InStore request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        requireManager(principal, IN_STORE);
        unassigned.dismiss(storeId, documentId, request.description(), principal.getId());
    }

    @DeleteMapping("/unassigned/{documentId}/dismissal")
    @PreAuthorize(EDIT)
    public void undismiss(@PathVariable UUID storeId, @PathVariable UUID documentId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        requireManager(principal, IN_STORE);
        unassigned.restore(storeId, documentId, principal.getId());
    }

    // --- przyjęcie bez wydania ---

    /** MM, które mogą być drugą stroną podanej: wydania do przyjęcia albo przyjęcia do wydania. */
    @GetMapping("/pairs")
    @PreAuthorize(VIEW)
    public List<TransferManual.Pair> pairs(@PathVariable UUID storeId, @RequestParam(required = false) UUID noteId,
            @RequestParam(required = false) UUID documentId, @RequestParam(required = false) UUID receiptId) {
        return pairs.candidates(storeId, noteId, documentId, receiptId);
    }

    /** „To ta MM”: do Mercalys nic nie wchodzi. */
    @PostMapping("/pairs")
    @PreAuthorize(EDIT)
    public TransferMovement link(@PathVariable UUID storeId, @Valid @RequestBody TransferNoteRequests.Link request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return pairs.link(storeId, request.receiptId(), request.noteId(), request.documentId(), principal.getId());
    }

    @DeleteMapping("/pairs/{receiptId}")
    @PreAuthorize(EDIT)
    public TransferMovement unlink(@PathVariable UUID storeId, @PathVariable UUID receiptId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return pairs.unlink(storeId, receiptId, principal.getId());
    }

    /** Szkic brakującego wydania do towaru, który drugi sklep już przyjął. */
    @PostMapping("/pairs/{receiptId}/issue")
    @PreAuthorize(EDIT)
    public TransferNoteResponse issueForReceipt(@PathVariable UUID storeId, @PathVariable UUID receiptId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return pairs.issue(storeId, receiptId, principal.getId());
    }

    /** „Skoryguj przyjęcie”: szkic, który zdejmuje cały towar ze stanu. */
    @PostMapping("/pairs/{receiptId}/correction")
    @PreAuthorize(EDIT)
    public TransferNoteResponse correctReceipt(@PathVariable UUID storeId, @PathVariable UUID receiptId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return pairs.correct(storeId, receiptId, principal.getId());
    }

    // --- wyjaśnione różnice ---

    /** „Wyjaśnione” przy różnicy, z opisem. */
    @PostMapping("/explanations")
    @PreAuthorize(EDIT)
    public TransferMovement explain(@PathVariable UUID storeId,
            @Valid @RequestBody TransferNoteRequests.Explain request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        requireManager(principal, EXPLAIN);
        return reports.explain(storeId, request.noteId(), request.documentId(), request.receiptId(),
                request.description(), principal.getId());
    }

    @DeleteMapping("/explanations")
    @PreAuthorize(EDIT)
    public TransferMovement unexplain(@PathVariable UUID storeId, @RequestParam(required = false) UUID noteId,
            @RequestParam(required = false) UUID documentId, @RequestParam(required = false) UUID receiptId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        requireManager(principal, EXPLAIN);
        return reports.unexplain(storeId, noteId, documentId, receiptId, principal.getId());
    }

    // --- wycofanie i poprawa ---

    /** MM, które można wycofać albo poprawić. */
    @GetMapping("/sources")
    @PreAuthorize(VIEW)
    public List<TransferSource> sources(@PathVariable UUID storeId) {
        return sources.list(storeId);
    }

    @GetMapping("/sources/details")
    @PreAuthorize(VIEW)
    public TransferSource source(@PathVariable UUID storeId, @RequestParam(required = false) UUID noteId,
            @RequestParam(required = false) UUID documentId) {
        return sources.details(storeId, noteId, documentId);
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
            @Valid @RequestBody TransferNoteRequests.AddLines request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.add(storeId, id, request.items(), principal.getId());
    }

    @PutMapping("/{id}/lines/{lineId}")
    @PreAuthorize(EDIT)
    public TransferNoteResponse change(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID lineId,
            @Valid @RequestBody TransferNoteRequests.ChangeLine request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.change(storeId, id, lineId, request, principal.getId());
    }

    @PostMapping("/{id}/approve")
    @PreAuthorize(EDIT)
    public TransferNoteResponse approve(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody TransferNoteRequests.Approve request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return pairs.approve(storeId, id, request, TransferNoteService.Actor.of(principal));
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
    public TransferNoteResponse restore(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.restore(storeId, id, principal.getId());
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
