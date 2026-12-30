package com.intermanage.backend.intake.controller;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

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

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.intake.dto.DeliveryResponse;
import com.intermanage.backend.intake.dto.EntryAcceptRequest;
import com.intermanage.backend.intake.dto.EntryArticleRequest;
import com.intermanage.backend.intake.dto.EntryNewArticleRequest;
import com.intermanage.backend.intake.dto.EntryPriceResponse;
import com.intermanage.backend.intake.dto.EntryProposal;
import com.intermanage.backend.intake.dto.IntakeSettingsRequest;
import com.intermanage.backend.intake.dto.IntakeSettingsResponse;
import com.intermanage.backend.intake.dto.InvoiceCandidate;
import com.intermanage.backend.intake.dto.InvoiceLinkRequest;
import com.intermanage.backend.intake.dto.SupplierSettingRequest;
import com.intermanage.backend.intake.service.DeliveryEntryService;
import com.intermanage.backend.intake.service.DeliveryIntakeService;
import com.intermanage.backend.intake.service.DeliveryInvoiceService;
import com.intermanage.backend.intake.service.IntakeSettingsService;

import jakarta.validation.Valid;

/**
 * Przyjęcie dostaw, kroki 2-5: faktura dostawy, „Wprowadź” (podgląd i akceptacja), ustawienia automatu i
 * „Przyjęcia warzyw i mięsa”. VIEW widzi, EDIT przypina faktury, wprowadza i zmienia ustawienia; ceny warzyw i mięsa
 * ustala przypisany pracownik działu (VIEW) albo EDIT.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/deliveries")
public class DeliveryAutomationController {

    private static final String STORE = " and @storeAccess.canAccess(authentication, #storeId)";
    private static final String VIEW = "hasAuthority('DELIVERY_INTAKE:VIEW')" + STORE;
    private static final String EDIT = "hasAuthority('DELIVERY_INTAKE:EDIT')" + STORE;

    private final DeliveryIntakeService intake;
    private final DeliveryInvoiceService invoices;
    private final DeliveryEntryService entries;
    private final IntakeSettingsService settings;

    public DeliveryAutomationController(DeliveryIntakeService intake, DeliveryInvoiceService invoices,
            DeliveryEntryService entries, IntakeSettingsService settings) {
        this.intake = intake;
        this.invoices = invoices;
        this.entries = entries;
        this.settings = settings;
    }

    /** Faktury do przypięcia: z {@code q} wyszukiwarka faktur sklepu, bez niego faktury sprzedawcy dostawy. */
    @GetMapping("/{id}/invoice-candidates")
    @PreAuthorize(VIEW)
    public List<InvoiceCandidate> candidates(@PathVariable UUID storeId, @PathVariable UUID id,
            @RequestParam(required = false) String q) {
        intake.testStore(storeId);
        return invoices.candidates(storeId, id, q);
    }

    @PutMapping("/{id}/invoice")
    @PreAuthorize(EDIT)
    public DeliveryResponse link(@PathVariable UUID storeId, @PathVariable UUID id,
            @RequestBody InvoiceLinkRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        invoices.link(storeId, id, request.invoiceId(), principal);
        return intake.response(storeId, id, principal);
    }

    /** „Wprowadź”: podgląd zmian (AI, ceny sugerowane, uwagi). */
    @PostMapping("/{id}/entry/preview")
    @PreAuthorize(EDIT)
    public DeliveryResponse preview(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        entries.propose(storeId, id, principal.getId());
        return intake.response(storeId, id, principal);
    }

    @GetMapping("/{id}/entry")
    @PreAuthorize(VIEW)
    public EntryProposal proposal(@PathVariable UUID storeId, @PathVariable UUID id) {
        intake.testStore(storeId);
        return entries.proposal(storeId, id);
    }

    /** Cena pozycji po zmianie podrodziny albo sztuk w opakowaniu w podglądzie (bez zapisu). */
    @GetMapping("/{id}/entry/lines/{no}/price")
    @PreAuthorize(VIEW)
    public EntryPriceResponse linePrice(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable int no,
            @RequestParam(required = false) String subfamily, @RequestParam(required = false) BigDecimal unitNet,
            @RequestParam(defaultValue = "false") boolean kitchen) {
        intake.testStore(storeId);
        return entries.linePrice(storeId, id, no, subfamily, unitNet, kitchen);
    }

    /** Artykuł z kartoteki dla pozycji bez EAN-u, której AI nie przypięło (albo przypięło źle). */
    @PutMapping("/{id}/entry/lines/{no}/article")
    @PreAuthorize(EDIT)
    public DeliveryResponse pickArticle(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable int no,
            @Valid @RequestBody EntryArticleRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        entries.pickArticle(storeId, id, no, request.itm8(), request.ean());
        return intake.response(storeId, id, principal);
    }

    /** Nowy artykuł z EAN-em z opakowania zamiast artykułu z kartoteki (AI nic nie znalazło albo dało zły). */
    @PutMapping("/{id}/entry/lines/{no}/new-article")
    @PreAuthorize(EDIT)
    public DeliveryResponse newArticle(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable int no,
            @Valid @RequestBody EntryNewArticleRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        entries.newArticle(storeId, id, no, request.ean(), principal.getId());
        return intake.response(storeId, id, principal);
    }

    @PostMapping("/{id}/entry/accept")
    @PreAuthorize(EDIT)
    public DeliveryResponse accept(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody EntryAcceptRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        entries.accept(storeId, id, request, principal.getId(), false);
        return intake.response(storeId, id, principal);
    }

    @PostMapping("/{id}/entry/reset")
    @PreAuthorize(EDIT)
    public DeliveryResponse reset(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        entries.reset(storeId, id, principal.getId());
        return intake.response(storeId, id, principal);
    }

    /** „Wygeneruj XML ponownie” po błędzie (np. makra zamknięcia): nowy plik faktury do programu sklepu. */
    @PostMapping("/{id}/entry/xml")
    @PreAuthorize(EDIT)
    public DeliveryResponse regenerateXml(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        entries.regenerateXml(storeId, id, principal.getId());
        return intake.response(storeId, id, principal);
    }

    /**
     * Zamknięcie dostawy makrem, gdy nie ruszyło samo (np. nowe artykuły wprowadzone ręcznie). {@code articlesConfirmed}:
     * pracownik potwierdził, że nowe artykuły faktury są w programie sklepu (bez tego 409 z {@code newArticlesPending}).
     */
    @PostMapping("/{id}/entry/close")
    @PreAuthorize(EDIT)
    public DeliveryResponse close(@PathVariable UUID storeId, @PathVariable UUID id,
            @RequestParam(defaultValue = "false") boolean articlesConfirmed,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        entries.closeNow(storeId, id, articlesConfirmed, principal.getId());
        return intake.response(storeId, id, principal);
    }

    @GetMapping("/settings")
    @PreAuthorize(VIEW)
    public IntakeSettingsResponse settings(@PathVariable UUID storeId) {
        intake.testStore(storeId);
        return settings.settings(storeId);
    }

    @PutMapping("/settings")
    @PreAuthorize(EDIT)
    public IntakeSettingsResponse saveSettings(@PathVariable UUID storeId,
            @Valid @RequestBody IntakeSettingsRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        return settings.saveStore(storeId, request, principal.getId());
    }

    @PutMapping("/settings/suppliers/{supplierId}")
    @PreAuthorize(EDIT)
    public IntakeSettingsResponse saveSupplier(@PathVariable UUID storeId, @PathVariable UUID supplierId,
            @Valid @RequestBody SupplierSettingRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        return settings.saveSupplier(storeId, supplierId, request, principal.getId());
    }
}
