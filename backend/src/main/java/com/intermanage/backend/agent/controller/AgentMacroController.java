package com.intermanage.backend.agent.controller;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.service.AgentDataUpdateService;
import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.agent.service.CadPriorityMacroService;
import com.intermanage.backend.agent.service.PluPriorityMacroService;
import com.intermanage.backend.agent.service.CorrectionMacroService;
import com.intermanage.backend.agent.service.InvoiceCloseMacroService;
import com.intermanage.backend.agent.service.PendingLabelsMacroService;
import com.intermanage.backend.agent.service.PriceControlMacroService;
import com.intermanage.backend.agent.service.ProtocolMacroService;
import com.intermanage.backend.agent.service.ProductFileMacroService;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.cadtop.dto.CadPriorityRequest;
import com.intermanage.backend.plucard.dto.PluPriorityRequest;
import com.intermanage.backend.collector.service.CollectorPromotionService;
import com.intermanage.backend.inventory.service.InventoryLoadService;
import com.intermanage.backend.promotion.component.PromoEntryMacro;
import com.intermanage.backend.promotion.service.PromotionRequestService;
import com.intermanage.backend.salefix.service.SaleFixService;

import jakarta.validation.Valid;

/**
 * Makra Mercalys na wolnym komputerze sklepu (agent sklepu), zlecane z przeglądarki, także z innego sklepu.
 * Zlecić może osoba z {@code DATA_TOOLS:EDIT} w tym sklepie (właściciel i Aderon zawsze); stan i komputery widzi
 * {@code DATA_TOOLS:VIEW}.
 *
 * <pre>
 * GET  /api/stores/{storeId}/agent-macros/computers         komputery z agentem: czy mogą wykonać makro
 * POST /api/stores/{storeId}/agent-macros/itm8-collect      {deliveryId, agentId?} zbierz brakujące ITM8 bonu
 * POST /api/stores/{storeId}/agent-macros/itm8-apply        {deliveryId, codes, agentId?} uzupełnij ITM8
 * POST /api/stores/{storeId}/agent-macros/mea-codes         {codes, agentId?} wpisz kody MEA (z listy do wpisania)
 * POST /api/stores/{storeId}/agent-macros/plu-codes        {items: [{ean, deposit?}], section, labelFormat, pluType,
 *                                                       shelfLifeDays?, agentId?} kody PLU dla nowych kodów 24
 * POST /api/stores/{storeId}/agent-macros/stock-transfer  {items: [{ean, quantity}], agentId?} przeniesienie stanów
 * POST /api/stores/{storeId}/agent-macros/deposits        {items: [{ean, deposit}], agentId?} same kaucje
 * POST /api/stores/{storeId}/agent-macros/pro-import        {files: [{code, name, dateFrom, dateTo, path}], agentId?}
 *                                                       ceny promocji z plików .PRO zapisanych w folderze sklepu
 * POST /api/stores/{storeId}/agent-macros/promo-entry       {code, start?, items: [{ean, price, dateTo, vatCode?}], agentId?}
 *                                                       promocje z Ustaw promocje, na końcu oczekujące etykiety i kasy
 * POST /api/stores/{storeId}/agent-macros/base-receive      {deliveryId, agentId?} wprowadź dostawę z bazy do Mercalys
 * POST /api/stores/{storeId}/agent-macros/base-close        {deliveryId, agentId?} Nr BL i zakończenie dostaw bonu
 * POST /api/stores/{storeId}/agent-macros/cad-priorities    {items, agentId?} ITM8 z cadencier: priorytet i aktywność
 * POST /api/stores/{storeId}/agent-macros/invoice-close     {ids, print, confirmed, agentId?} zamknij faktury z kolejki
 * POST /api/stores/{storeId}/agent-macros/correction        {invoiceId?, protocolType, print, confirmed, items, agentId?}
 *                                                       korekta bonu bez pytania przed zakończeniem
 * POST /api/stores/{storeId}/agent-macros/data-update     {mode: ALL|MISSING, agentId?, jobId?} aktualizacja danych z Mercalys
 *                                                       jako makro na komputerze sklepu (IMPORTS:EDIT albo DATA_TOOLS:EDIT)
 * GET  /api/stores/{storeId}/agent-macros/pending-labels    oczekujące etykiety i ceny na kasy: następny start automatu
 *                                                       (STORE_AGENT:VIEW albo DATA_TOOLS:VIEW)
 * POST /api/stores/{storeId}/agent-macros/protocol          protokół z zapisanego pliku PROTO: utworzenie, wczytanie
 *                                                       z historii przenośnego, Zakończ i wydruk (DATA_TOOLS:VIEW)
 * POST /api/stores/{storeId}/agent-macros/pending-labels    wywołaj teraz, bez zmiany harmonogramu
 *                                                       (STORE_AGENT:EDIT albo DATA_TOOLS:EDIT)
 * POST /api/stores/{storeId}/agent-macros/pending-labels/price-change   makro promocji skopiowane do Schowka: odliczanie
 *                                                       do wydruku etykiet i wysłania na kasy (STORE_AGENT:VIEW albo DATA_TOOLS:VIEW)
 * GET  /api/stores/{storeId}/agent-macros/recent            trwające i ostatnie makra, trwająca aktualizacja danych
 * GET  /api/stores/{storeId}/agent-macros/{id}              stan (odliczanie, w toku, wynik, zebrane kody)
 * POST /api/stores/{storeId}/agent-macros/{id}/cancel       anuluje przed startem na komputerze
 * POST /api/stores/{storeId}/agent-macros/{id}/retry        ponawia makro nowych artykułów, zmian cen, promocji, protokołu
 *                                                       albo korekty
 * POST /api/stores/{storeId}/agent-macros/{id}/resume       nieudane makro z krokami od kroku, na którym stanęło,
 *                                                       a zamknięcie faktur od początku (pomija zrobione)
 * POST /api/stores/{storeId}/agent-macros/{id}/loaded       pliki nieudanego makra wczytał człowiek
 * POST /api/stores/{storeId}/agent-macros/supplier-origin/restore   jeszcze raz Pochodz. 1 u dostawców bazy, gdy makro
 *                                                       nowych artykułów stanęło (do tego czasu inne makra czekają)
 * POST /api/stores/{storeId}/agent-macros/supplier-origin/confirm   osoba sprawdziła w Mercalys, że mają 1
 * GET  /api/stores/{storeId}/agent-macros/product-file?fileName=  czy zapisany plik wczyta komputer sklepu
 * </pre>
 */
@RestController
@RequestMapping("/api/stores/{storeId}/agent-macros")
public class AgentMacroController {

    private static final String VIEW =
            "hasAuthority('DATA_TOOLS:VIEW') and @storeAccess.canAccess(authentication, #storeId)";
    private static final String EDIT =
            "hasAuthority('DATA_TOOLS:EDIT') and @storeAccess.canAccess(authentication, #storeId)";
    /** Stan zlecenia i komputery: też przecena z karty artykułu ({@code INVENTORY:EDIT}), zlecana na komputer sklepu. */
    private static final String FOLLOW = "hasAnyAuthority('DATA_TOOLS:VIEW', 'INVENTORY:EDIT', 'INVENTORY_COUNT:EDIT')"
            + " and @storeAccess.canAccess(authentication, #storeId)";

    private final AgentMacroService macros;

    private final ProductFileMacroService productFiles;

    private final PriceControlMacroService priceControl;

    private final CadPriorityMacroService cadPriorities;

    private final InvoiceCloseMacroService invoiceClose;

    private final AgentDataUpdateService dataUpdates;

    private final CollectorPromotionService collectorPromotions;
    private final PromotionRequestService assistantPromotions;
    private final SaleFixService saleFixes;

    private final PendingLabelsMacroService pendingLabels;

    private final CorrectionMacroService corrections;

    private final PluPriorityMacroService pluPriorities;

    private final ProtocolMacroService protocols;

    private final InventoryLoadService inventoryLoads;

    public AgentMacroController(AgentMacroService macros, ProductFileMacroService productFiles,
            PriceControlMacroService priceControl, CadPriorityMacroService cadPriorities,
            InvoiceCloseMacroService invoiceClose, AgentDataUpdateService dataUpdates,
            CollectorPromotionService collectorPromotions, PromotionRequestService assistantPromotions,
            SaleFixService saleFixes,
            PendingLabelsMacroService pendingLabels,
            CorrectionMacroService corrections, PluPriorityMacroService pluPriorities,
            ProtocolMacroService protocols, InventoryLoadService inventoryLoads) {
        this.inventoryLoads = inventoryLoads;
        this.protocols = protocols;
        this.pluPriorities = pluPriorities;
        this.corrections = corrections;
        this.pendingLabels = pendingLabels;
        this.collectorPromotions = collectorPromotions;
        this.assistantPromotions = assistantPromotions;
        this.saleFixes = saleFixes;
        this.dataUpdates = dataUpdates;
        this.invoiceClose = invoiceClose;
        this.cadPriorities = cadPriorities;
        this.priceControl = priceControl;
        this.macros = macros;
        this.productFiles = productFiles;
    }

    @GetMapping("/computers")
    @PreAuthorize(FOLLOW)
    public List<AgentMacroApi.Computer> computers(@PathVariable UUID storeId) {
        return macros.computers(storeId);
    }

    @PostMapping("/itm8-collect")
    @PreAuthorize("hasAuthority('BASE_DELIVERY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job itm8Collect(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.Itm8CollectRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.itm8Collect(storeId, request, principal.getId());
    }

    @PostMapping("/itm8-apply")
    @PreAuthorize("hasAuthority('BASE_DELIVERY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job itm8Apply(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.Itm8ApplyRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.itm8Apply(storeId, request, principal.getId());
    }

    @PostMapping("/mea-codes")
    @PreAuthorize("hasAuthority('MEA_CODES:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job meaCodes(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.MeaCodesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.meaCodes(storeId, request, principal.getId());
    }

    @PostMapping("/plu-codes")
    @PreAuthorize("hasAuthority('DATA_ENTRY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job pluCodes(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.PluCodesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.pluCodes(storeId, request, principal.getId());
    }

    @PostMapping("/deposits")
    @PreAuthorize("hasAuthority('DATA_ENTRY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job deposits(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.DepositsRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.deposits(storeId, request, principal.getId());
    }

    @PostMapping("/stock-transfer")
    @PreAuthorize("hasAuthority('DATA_ENTRY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job stockTransfer(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.StockTransferRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.stockTransfer(storeId, request, principal.getId());
    }

    @PostMapping("/pro-import")
    @PreAuthorize("hasAnyAuthority('LEAFLET:EDIT', 'PROMO_SETUP:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job proImport(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.ProImportRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.proImport(storeId, request, principal.getId());
    }

    @PostMapping("/promo-entry")
    @PreAuthorize("hasAuthority('PROMO_SETUP:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job promoEntry(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.PromoEntryRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.promoEntry(storeId, request, principal.getId());
    }

    @PostMapping("/base-receive")
    @PreAuthorize("hasAuthority('BASE_DELIVERY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job baseReceive(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.BaseDeliveryRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.baseReceive(storeId, request, principal.getId());
    }

    @PostMapping("/base-close")
    @PreAuthorize("hasAuthority('BASE_DELIVERY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job baseClose(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.BaseDeliveryRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.baseClose(storeId, request, principal.getId());
    }

    @PostMapping("/cad-priorities")
    @PreAuthorize("hasAuthority('CAD_PRIORITY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job cadPriorities(@PathVariable UUID storeId,
            @Valid @RequestBody CadPriorityRequest.Remote request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return cadPriorities.run(storeId, request, principal.getId());
    }

    @PostMapping("/plu-priorities")
    @PreAuthorize("hasAuthority('PLU_PRIORITY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job pluPriorities(@PathVariable UUID storeId,
            @Valid @RequestBody PluPriorityRequest.Remote request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return pluPriorities.run(storeId, request, principal.getId());
    }

    @PostMapping("/invoice-close")
    @PreAuthorize("hasAuthority('DATA_ENTRY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job invoiceClose(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.InvoiceCloseRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return invoiceClose.run(storeId, request, principal.getId());
    }

    @PostMapping("/correction")
    @PreAuthorize("hasAuthority('DATA_ENTRY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job correction(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.CorrectionRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return corrections.run(storeId, request, principal.getId());
    }

    /**
     * Protokół z pliku zapisanego przed chwilą w oknie protokołu: VIEW, bo protokół zapisuje pracownik działu
     * z {@code DATA_TOOLS:VIEW}, a makro wprowadza tylko ten plik.
     */
    @PostMapping("/protocol")
    @PreAuthorize("hasAnyAuthority('DATA_ENTRY:VIEW', 'BASE_DELIVERY:VIEW', 'PROTOCOL_ENTRY:VIEW', 'COLLECTOR_LISTS:VIEW')"
            + " and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job protocol(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.ProtocolRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return protocols.run(storeId, request, principal.getId());
    }

    /** Aktualizacja danych z Mercalys ze strony (dotąd tylko przy starcie komputera i z menu ikony agenta). */
    @PostMapping("/data-update")
    @PreAuthorize("hasAnyAuthority('IMPORTS:EDIT', 'DATA_ENTRY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job dataUpdate(@PathVariable UUID storeId,
            @Valid @RequestBody AgentMacroApi.DataUpdateRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return dataUpdates.request(storeId, request, principal.getId());
    }

    @GetMapping("/pending-labels")
    @PreAuthorize("hasAnyAuthority('STORE_AGENT:VIEW', 'DATA_TOOLS:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.PendingLabelsStatus pendingLabelsStatus(@PathVariable UUID storeId) {
        return pendingLabels.status(storeId);
    }

    @PostMapping("/pending-labels")
    @PreAuthorize("hasAnyAuthority('STORE_AGENT:EDIT', 'DATA_TOOLS:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public AgentMacroApi.Job pendingLabelsNow(@PathVariable UUID storeId,
            @RequestBody(required = false) Map<String, UUID> body, @AuthenticationPrincipal AppUserPrincipal principal) {
        return pendingLabels.runNow(storeId, body == null ? null : body.get("agentId"), principal.getId());
    }

    /** Makro promocji skopiowane do Schowka: serwer nie zobaczy jego końca, więc odliczanie od skopiowania. */
    @PostMapping("/pending-labels/price-change")
    @PreAuthorize("hasAnyAuthority('STORE_AGENT:VIEW', 'DATA_TOOLS:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void pendingLabelsPriceChange(@PathVariable UUID storeId) {
        pendingLabels.priceChanged(storeId, Instant.now());
    }

    @GetMapping("/recent")
    @PreAuthorize(VIEW)
    public AgentMacroApi.Activity recent(@PathVariable UUID storeId) {
        return macros.activity(storeId).withWaitingFiles(productFiles.waiting(storeId));
    }

    @GetMapping("/{id}")
    @PreAuthorize(FOLLOW)
    public AgentMacroApi.Job get(@PathVariable UUID storeId, @PathVariable UUID id) {
        return macros.get(storeId, id);
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(EDIT)
    public AgentMacroApi.Job cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.cancel(storeId, id, principal.getId());
    }

    /** Makro czekające na start przeniesione na wybrany komputer ({@code agentId} pusty: wybiera serwer). */
    @PostMapping("/{id}/move")
    @PreAuthorize(EDIT)
    public AgentMacroApi.Job move(@PathVariable UUID storeId, @PathVariable UUID id,
            @RequestBody(required = false) Map<String, UUID> body) {
        return macros.move(storeId, id, body == null ? null : body.get("agentId"));
    }

    /** „Przywróć” po anulowaniu: zlecenie wraca do kolejki na swoje miejsce. */
    @PostMapping("/{id}/restore")
    @PreAuthorize(EDIT)
    public AgentMacroApi.Job restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return macros.restore(storeId, id);
    }

    @PostMapping("/supplier-origin/restore")
    @PreAuthorize(EDIT)
    public AgentMacroApi.Job restoreSuppliers(@PathVariable UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macros.restoreSuppliers(storeId, principal.getId());
    }

    @PostMapping("/supplier-origin/confirm")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void suppliersRestored(@PathVariable UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        macros.suppliersRestoredByHand(storeId, principal.getId());
    }

    @GetMapping("/product-file")
    @PreAuthorize(VIEW)
    public AgentMacroApi.ProductFileExpected productFile(@PathVariable UUID storeId, @RequestParam String fileName) {
        return new AgentMacroApi.ProductFileExpected(productFiles.expected(storeId, fileName));
    }

    /** Jak „Tak” na pytanie o nowe artykuły, więc wystarcza praca w narzędziu. */
    @PostMapping("/{id}/loaded")
    @PreAuthorize(VIEW)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void loaded(@PathVariable UUID storeId, @PathVariable UUID id) {
        productFiles.loadedByHand(storeId, id);
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize(EDIT)
    public AgentMacroApi.Job retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        String kind = macros.get(storeId, id).kind();
        if (kind.equals(AgentMacroKind.PRICE_CONTROL.name())) {
            return priceControl.retry(storeId, id, principal.getId());
        }
        if (kind.equals(AgentMacroKind.PROMO_ENTRY.name())) {
            if (assistantPromotions.owns(storeId, id)) {
                return assistantPromotions.retryMacro(storeId, id, principal.getId());
            }
            // Ustaw promocje: ponowienie = wznowienie w tej samej operacji Mercalys.
            return collectorPromotions.owns(storeId, id)
                    ? collectorPromotions.retryMacro(storeId, id, principal.getId())
                    : macros.resume(storeId, id, principal.getId(), PromoEntryMacro::resume);
        }
        if (kind.equals(AgentMacroKind.CORRECTION.name())) {
            return corrections.retry(storeId, id, principal.getId());
        }
        if (kind.equals(AgentMacroKind.PROTOCOL.name())) {
            return protocols.retry(storeId, id, principal.getId());
        }
        if (kind.equals(AgentMacroKind.INVENTORY_LOAD.name())) {
            return inventoryLoads.retry(storeId, id, principal.getId(), principal.getUsername());
        }
        if (kind.equals(AgentMacroKind.REGULAR_PRICE.name()) && assistantPromotions.owns(storeId, id)) {
            return assistantPromotions.retryMacro(storeId, id, principal.getId());
        }
        if (kind.equals(AgentMacroKind.SALE_FIX.name())) {
            return saleFixes.retryMacro(storeId, id, principal.getId());
        }
        return productFiles.retry(storeId, id, principal.getId());
    }

    /** Nowe zlecenie od kroku, na którym nieudane makro stanęło (409, gdy się nie da albo już wznowione). */
    @PostMapping("/{id}/resume")
    @PreAuthorize(EDIT)
    public AgentMacroApi.Job resume(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        String kind = macros.get(storeId, id).kind();
        if (kind.equals(AgentMacroKind.PRODUCT_FILES.name())) {
            return productFiles.resume(storeId, id, principal.getId());
        }
        if (kind.equals(AgentMacroKind.CAD_PRIORITY.name())) {
            return cadPriorities.resume(storeId, id, principal.getId());
        }
        if (kind.equals(AgentMacroKind.PLU_PRIORITY.name())) {
            return pluPriorities.resume(storeId, id, principal.getId());
        }
        if (kind.equals(AgentMacroKind.PROMO_ENTRY.name())) {
            if (assistantPromotions.owns(storeId, id)) {
                return assistantPromotions.retryMacro(storeId, id, principal.getId());
            }
            return collectorPromotions.owns(storeId, id)
                    ? collectorPromotions.resumeMacro(storeId, id, principal.getId())
                    : macros.resume(storeId, id, principal.getId(), PromoEntryMacro::resume);
        }
        if (kind.equals(AgentMacroKind.INVOICE_CLOSE.name())) {
            return invoiceClose.resume(storeId, id, principal.getId());
        }
        return macros.resume(storeId, id, principal.getId());
    }
}
