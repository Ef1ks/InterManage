package com.intermanage.backend.deliprice.controller;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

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

import com.intermanage.backend.deliprice.dto.CalculationScope;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.dataentry.service.DataEntryService;
import com.intermanage.backend.deliprice.dto.CalculationImportRequest;
import com.intermanage.backend.deliprice.dto.CalculationImportResponse;
import com.intermanage.backend.deliprice.dto.CalculationImportUndoRequest;
import com.intermanage.backend.deliprice.dto.FinishedProductResponse;
import com.intermanage.backend.deliprice.dto.PriceCalculationRequest;
import com.intermanage.backend.deliprice.dto.PriceCalculationResponse;
import com.intermanage.backend.deliprice.dto.PriceCalculationSummary;
import com.intermanage.backend.deliprice.dto.PriceChangeResponse;
import com.intermanage.backend.deliprice.dto.PriceProductResponse;
import com.intermanage.backend.deliprice.dto.PurchaseFileLine;
import com.intermanage.backend.deliprice.dto.PurchaseFileRequest;
import com.intermanage.backend.deliprice.dto.RefreshPricesRequest;
import com.intermanage.backend.deliprice.service.PriceCalculationFileService;
import com.intermanage.backend.deliprice.service.PriceCalculationService;

import jakarta.validation.Valid;

/** Kalkulator cen garmażu sklepu. Podgląd: DELI_PRICES:VIEW, tworzenie i zmiany kalkulacji: DELI_PRICES:EDIT. */
@RestController
@RequestMapping("/api/stores/{storeId}/price-calculations")
public class PriceCalculationController {

    private static final String VIEW =
            "hasAuthority('DELI_PRICES:VIEW') and @storeAccess.canAccess(authentication, #storeId)";
    private static final String EDIT =
            "hasAuthority('DELI_PRICES:EDIT') and @storeAccess.canAccess(authentication, #storeId)";

    /** Receptury kuchni (DELI_PRICES) albo wędzarni (BUTCHER_PRODUCTION), zależnie od {@code scope}. */
    private static final String VIEW_SCOPED = "(#scope != null and #scope.name() == 'SMOKEHOUSE'"
            + " ? hasAuthority('BUTCHER_PRODUCTION:VIEW') : hasAuthority('DELI_PRICES:VIEW'))"
            + " and @storeAccess.canAccess(authentication, #storeId)";
    private static final String EDIT_SCOPED = "(#scope != null and #scope.name() == 'SMOKEHOUSE'"
            + " ? hasAuthority('BUTCHER_PRODUCTION:EDIT') : hasAuthority('DELI_PRICES:EDIT'))"
            + " and @storeAccess.canAccess(authentication, #storeId)";
    private static final String ANY_VIEW = "hasAnyAuthority('DELI_PRICES:VIEW', 'BUTCHER_PRODUCTION:VIEW')"
            + " and @storeAccess.canAccess(authentication, #storeId)";

    private final PriceCalculationService service;
    private final PriceCalculationFileService fileService;

    public PriceCalculationController(PriceCalculationService service, PriceCalculationFileService fileService) {
        this.service = service;
        this.fileService = fileService;
    }

    /** Kalkulacje do pliku CADBEZP: cena zakupu z kartoteki i z kosztu kalkulacji. */
    @GetMapping("/cadbezp")
    @PreAuthorize(VIEW_SCOPED)
    public List<PurchaseFileLine> purchaseFileLines(@PathVariable UUID storeId, @RequestParam(defaultValue = "KITCHEN") CalculationScope scope) {
        return fileService.lines(storeId, scope);
    }

    /** Plik CADBEZP jednego dostawcy, który zmienia w kartotece tylko cenę zakupu. */
    @PostMapping("/cadbezp")
    @PreAuthorize(VIEW_SCOPED)
    public ResponseEntity<byte[]> purchaseFile(@PathVariable UUID storeId,
            @Valid @RequestBody PurchaseFileRequest request, @RequestParam(defaultValue = "KITCHEN") CalculationScope scope) {
        DataEntryService.ExportFile file = fileService.file(storeId, request.calculationIds(), scope);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType("application/vnd.ms-excel"))
                .body(file.content());
    }

    @GetMapping
    @PreAuthorize(VIEW_SCOPED)
    public List<PriceCalculationSummary> list(@PathVariable UUID storeId, @RequestParam(defaultValue = "KITCHEN") CalculationScope scope) {
        return service.list(storeId, scope);
    }

    /** Gotowe wyroby z działów garmażu (nomenklatury 24, 36, 46) do wyboru w kreatorze. */
    @GetMapping("/finished-products")
    @PreAuthorize(VIEW)
    public List<FinishedProductResponse> finishedProducts(@PathVariable UUID storeId) {
        return service.finishedProducts(storeId);
    }

    /** Automatyczny import: zaznaczone wyroby z nomenklatury 36 dostają kalkulacje bez przepisu. */
    @PostMapping("/import")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(EDIT)
    public CalculationImportResponse importWithoutRecipe(@PathVariable UUID storeId,
            @Valid @RequestBody CalculationImportRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.importWithoutRecipe(storeId, request.productIds(), principal.getId());
    }

    /** Toast "Cofnij" po imporcie; kalkulacje, które dostały już przepis, zostają. */
    @PostMapping("/import/undo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(EDIT)
    public void undoImport(@PathVariable UUID storeId, @Valid @RequestBody CalculationImportUndoRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.undoImport(storeId, request.ids(), principal.getId());
    }

    /** Ceny sprzedaży wszystkich kalkulacji do Excela: EAN, nazwa, cena brutto, VAT. */
    @GetMapping("/export/xlsx")
    @PreAuthorize(VIEW_SCOPED)
    public ResponseEntity<byte[]> export(@PathVariable UUID storeId, @RequestParam(defaultValue = "KITCHEN") CalculationScope scope) {
        PriceCalculationService.ExportFile file = service.export(storeId, scope);
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }

    /**
     * Podgląd "Odśwież ceny" (bez zmian): nowe wyliczone ceny i które kalkulacje wymagają decyzji.
     * {@code calculationId} - jedna kalkulacja, bez niego wszystkie.
     */
    @PostMapping("/refresh-prices/preview")
    @PreAuthorize(EDIT_SCOPED)
    public List<PriceChangeResponse> previewRefresh(@PathVariable UUID storeId,
            @RequestParam(required = false) UUID calculationId, @RequestParam(defaultValue = "KITCHEN") CalculationScope scope) {
        return service.previewRefresh(storeId, calculationId, scope);
    }

    /** "Odśwież ceny" z decyzjami z podglądu: składniki dostają ceny z ostatniej dostawy PZ, a bez niej z kartoteki. */
    @PostMapping("/refresh-prices")
    @PreAuthorize(EDIT_SCOPED)
    public List<PriceCalculationSummary> refreshPrices(@PathVariable UUID storeId,
            @Valid @RequestBody RefreshPricesRequest request, @RequestParam(defaultValue = "KITCHEN") CalculationScope scope,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.refresh(storeId, request, scope, principal.getId());
    }

    /**
     * Składniki z kartoteki: od 3 znaków, słowa w dowolnej kolejności, jak w zamówieniu garmażu; z ceną z ostatniej
     * dostawy albo z kartoteki. {@code nomenclatures} (rejony, rodziny, podrodziny) zawęża wyszukiwanie, a z nim
     * zapytanie może być puste.
     */
    /** Kartoteka składników z ceną; ten sam panel ma edytor receptur rzeźni, więc wystarcza też uprawnienie rzeźni. */
    @GetMapping("/products")
    @PreAuthorize("hasAnyAuthority('DELI_PRICES:VIEW', 'BUTCHER_PRODUCTION:VIEW')"
            + " and @storeAccess.canAccess(authentication, #storeId)")
    public List<PriceProductResponse> searchProducts(@PathVariable UUID storeId,
            @RequestParam(defaultValue = "") String query,
            @RequestParam(required = false) List<String> nomenclatures) {
        return service.searchProducts(storeId, query, nomenclatures == null ? List.of() : nomenclatures);
    }

    /** Podgląd kalkulacji, też wędzarni (receptura pokazuje swoją kalkulację). */
    @GetMapping("/{id}")
    @PreAuthorize(ANY_VIEW)
    public PriceCalculationResponse get(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.get(storeId, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(EDIT)
    public PriceCalculationResponse create(@PathVariable UUID storeId, @Valid @RequestBody PriceCalculationRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @PutMapping("/{id}")
    @PreAuthorize(EDIT)
    public PriceCalculationResponse update(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody PriceCalculationRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.update(storeId, id, request, principal.getId());
    }

    /** Usunięcie to znacznik; {@code POST .../restore} przywraca kalkulację. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(EDIT)
    public void delete(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.delete(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(EDIT)
    public PriceCalculationResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }
}
