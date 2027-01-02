package com.intermanage.backend.inventory.controller;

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

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.inventory.dto.InventoryDtos;
import com.intermanage.backend.inventory.service.StoreInventoryService;

import jakarta.validation.Valid;

/**
 * Inwentura prowadzona w Mercalys: numer i początek liczenia (zmienia kierownik z {@code INVENTORY_COUNT:EDIT}), pliki
 * i policzone artykuły w porównaniu ze stanem z dnia zatrzymania. Pliki wgrywa się w {@code /collector-files/{id}/load}.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/inventories")
public class StoreInventoryController {

    private static final String VIEW = "hasAuthority('INVENTORY_COUNT:VIEW') and " + Access.STORE;
    private static final String EDIT = "hasAuthority('INVENTORY_COUNT:EDIT') and " + Access.STORE;

    private final StoreInventoryService service;

    public StoreInventoryController(StoreInventoryService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public List<InventoryDtos.Inventory> list(@PathVariable UUID storeId) {
        return service.list(storeId);
    }

    /** Trwająca inwentura; widzi ją też osoba, która wgrywa pliki z Kolektorów i Wprowadzania danych. */
    @GetMapping("/current")
    @PreAuthorize("hasAnyAuthority('INVENTORY_COUNT:VIEW', 'DATA_TOOLS:VIEW') and " + Access.STORE)
    public InventoryDtos.Current current(@PathVariable UUID storeId) {
        return service.current(storeId);
    }

    @PostMapping
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.CREATED)
    public InventoryDtos.Inventory create(@PathVariable UUID storeId,
            @Valid @RequestBody InventoryDtos.SaveRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @PutMapping("/{id}")
    @PreAuthorize(EDIT)
    public InventoryDtos.Inventory update(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody InventoryDtos.SaveRequest request) {
        return service.update(storeId, id, request);
    }

    @PostMapping("/{id}/close")
    @PreAuthorize(EDIT)
    public InventoryDtos.Inventory close(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.close(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/reopen")
    @PreAuthorize(EDIT)
    public InventoryDtos.Inventory reopen(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.reopen(storeId, id);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    public InventoryDtos.Details details(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.details(storeId, id);
    }

    /** Policzone obok stanu z dnia zatrzymania, z różnicą. */
    @GetMapping("/{id}/articles")
    @PreAuthorize(VIEW)
    public InventoryDtos.Articles articles(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid InventoryDtos.Filter filter, @RequestParam(defaultValue = "0") int offset,
            @RequestParam(defaultValue = "100") int limit) {
        return service.articles(storeId, id, filter, offset, limit);
    }

    /** Wydruk wszystkich artykułów pasujących do filtrów. */
    @GetMapping("/{id}/articles/pdf")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> pdf(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid InventoryDtos.Filter filter, @AuthenticationPrincipal AppUserPrincipal principal) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename("roznice-inwentaryzacji.pdf", StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.APPLICATION_PDF)
                .body(service.pdf(storeId, id, filter, principal.getUsername()));
    }

    /** Wynik całej inwentury według rejonów i rodzin, bez filtrów. */
    @GetMapping("/{id}/nomenclatures")
    @PreAuthorize(VIEW)
    public List<InventoryDtos.NomenclatureResult> nomenclatures(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.nomenclatures(storeId, id);
    }

    /** Ile artykułów ze stanem na plusie albo na minusie jest policzonych, w całym sklepie i w nomenklaturach. */
    @GetMapping("/{id}/progress")
    @PreAuthorize(VIEW)
    public InventoryDtos.Progress progress(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.progress(storeId, id);
    }

    /** Marki i ostatni dostawcy do filtrów różnic. */
    @GetMapping("/{id}/filter-options")
    @PreAuthorize(VIEW)
    public InventoryDtos.FilterOptions filterOptions(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.filterOptions(storeId, id);
    }

    /** Ręczna zmiana policzonej ilości; w Mercalys poprawia ją człowiek. */
    @PostMapping("/{id}/corrections")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void correct(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody InventoryDtos.CorrectionRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.correct(storeId, id, request, principal.getId());
    }

    @DeleteMapping("/{id}/corrections/{correctionId}")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void undoCorrection(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID correctionId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.undoCorrection(storeId, id, correctionId, principal.getId());
    }

    /** Zatrzymuje stany na ostatnim raporcie kartoteki, bez czekania na raport z wybranego dnia. */
    @PostMapping("/{id}/freeze")
    @PreAuthorize(EDIT)
    public InventoryDtos.Inventory freeze(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.freeze(storeId, id);
    }
}
