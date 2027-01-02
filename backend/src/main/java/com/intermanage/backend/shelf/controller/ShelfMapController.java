package com.intermanage.backend.shelf.controller;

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
import com.intermanage.backend.shelf.dto.ShelfDtos;
import com.intermanage.backend.shelf.service.ShelfFeatureService;
import com.intermanage.backend.shelf.service.ShelfMapService;

import jakarta.validation.Valid;

/**
 * Mapa sklepu 2D i produkty na półkach. Moduł włącza tylko właściciel; wyłączony daje 403 na każdym endpoincie
 * poza odczytem przełącznika. VIEW: podgląd mapy, sprzątanie i przenoszenie produktów. EDIT: układ mapy.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/shelf-map")
public class ShelfMapController {

    static final String VIEW = "hasAuthority('SHELF_MAP:VIEW') and " + Access.STORE;
    /** Układ mapy czytają też Daty ważności i Obchody. */
    static final String ANY_VIEW = "hasAnyAuthority('SHELF_MAP:VIEW', 'SHELF_EXPIRY:VIEW', 'SHELF_ROUNDS:VIEW') and "
            + Access.STORE;
    static final String EXPIRY = "hasAuthority('SHELF_EXPIRY:VIEW') and " + Access.STORE;
    static final String ROUNDS = "hasAuthority('SHELF_ROUNDS:VIEW') and " + Access.STORE;
    static final String EDIT = "hasAuthority('SHELF_MAP:EDIT') and " + Access.STORE;

    private final ShelfFeatureService features;
    private final ShelfMapService service;

    public ShelfMapController(ShelfFeatureService features, ShelfMapService service) {
        this.features = features;
        this.service = service;
    }

    @GetMapping("/feature")
    @PreAuthorize(Access.STORE)
    public ShelfDtos.Feature feature(@PathVariable UUID storeId) {
        return features.get(storeId);
    }

    @PutMapping("/feature")
    @PreAuthorize("hasAuthority('ROLE_OWNER') and " + Access.STORE)
    public ShelfDtos.Feature setFeature(@PathVariable UUID storeId, @RequestBody ShelfDtos.FeatureRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return features.set(storeId, request.enabled(), principal.getId());
    }

    @GetMapping
    @PreAuthorize(ANY_VIEW)
    public ShelfDtos.MapResponse map(@PathVariable UUID storeId) {
        features.require(storeId);
        return service.map(storeId);
    }

    @PutMapping
    @PreAuthorize(EDIT)
    public ShelfDtos.MapResponse save(@PathVariable UUID storeId, @Valid @RequestBody ShelfDtos.MapRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return service.save(storeId, request, principal.getId());
    }

    @PostMapping("/restore")
    @PreAuthorize(EDIT)
    public ShelfDtos.MapResponse restore(@PathVariable UUID storeId,
            @Valid @RequestBody ShelfDtos.RestoreMapRequest request) {
        features.require(storeId);
        return service.restore(storeId, request.at());
    }

    @GetMapping("/shelves/{shelfId}/products")
    @PreAuthorize(VIEW)
    public ShelfDtos.ShelfProducts products(@PathVariable UUID storeId, @PathVariable UUID shelfId) {
        features.require(storeId);
        return service.products(storeId, shelfId);
    }

    @PostMapping("/shelves/{shelfId}/products")
    @PreAuthorize(VIEW)
    public ShelfDtos.ProductsChange add(@PathVariable UUID storeId, @PathVariable UUID shelfId,
            @Valid @RequestBody ShelfDtos.AddProductRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return service.add(storeId, shelfId, request.itm8(), principal.getId());
    }

    @PostMapping("/shelves/{shelfId}/products/batch")
    @PreAuthorize(VIEW)
    public ShelfDtos.ProductsChange addMany(@PathVariable UUID storeId, @PathVariable UUID shelfId,
            @Valid @RequestBody ShelfDtos.Itm8sRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return service.addMany(storeId, shelfId, request.itm8s(), principal.getId());
    }

    @PostMapping("/placements")
    @PreAuthorize(VIEW)
    public List<ShelfDtos.Placement> placements(@PathVariable UUID storeId,
            @Valid @RequestBody ShelfDtos.Itm8sRequest request) {
        features.require(storeId);
        return service.placements(storeId, request.itm8s());
    }

    @GetMapping("/elements/{elementId}/pdf")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> rackPdf(@PathVariable UUID storeId, @PathVariable UUID elementId) {
        features.require(storeId);
        ShelfMapService.RackPrint print = service.rackPrint(storeId, elementId);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename(print.fileName()).build().toString())
                .body(print.pdf());
    }

    @PostMapping("/shelves/{shelfId}/products/from-nomenclatures")
    @PreAuthorize(VIEW)
    public ShelfDtos.ProductsChange fromNomenclatures(@PathVariable UUID storeId, @PathVariable UUID shelfId,
            @Valid @RequestBody ShelfDtos.NomenclaturesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return service.addFromNomenclatures(storeId, shelfId, request.codes(), principal.getId());
    }

    @PostMapping("/shelf-products/remove")
    @PreAuthorize(VIEW)
    public ShelfDtos.ProductsChange remove(@PathVariable UUID storeId, @Valid @RequestBody ShelfDtos.IdsRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return service.remove(storeId, request.ids(), principal.getId());
    }

    @PostMapping("/shelf-products/restore")
    @PreAuthorize(VIEW)
    public ShelfDtos.ProductsChange restoreProducts(@PathVariable UUID storeId,
            @Valid @RequestBody ShelfDtos.IdsRequest request) {
        features.require(storeId);
        return service.restoreProducts(storeId, request.ids());
    }

    @PostMapping("/shelf-products/move")
    @PreAuthorize(VIEW)
    public ShelfDtos.ProductsChange move(@PathVariable UUID storeId, @Valid @RequestBody ShelfDtos.MoveRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return service.move(storeId, request.ids(), request.shelfId(), principal.getId());
    }

    /** Etykiety z kodami regałów i półek (PDF); {@code elementIds}: regały, palety albo alejki, bez nich wszystko. */
    @GetMapping("/labels/pdf")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> labels(@PathVariable UUID storeId,
            @RequestParam(required = false) List<UUID> elementIds,
            @RequestParam(defaultValue = "false") boolean shelves) {
        features.require(storeId);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline()
                        .filename("kody-polek.pdf").build().toString())
                .body(service.labels(storeId, elementIds, shelves));
    }

    @PostMapping("/shelves/{shelfId}/clear")
    @PreAuthorize(VIEW)
    public ShelfDtos.ProductsChange clear(@PathVariable UUID storeId, @PathVariable UUID shelfId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return service.clear(storeId, shelfId, principal.getId());
    }

    /** Paleta albo regał zamienia się miejscem z innym (codzienna praca na sali, więc VIEW, nie układ mapy). */
    @PostMapping("/elements/swap")
    @PreAuthorize(VIEW)
    public ShelfDtos.MapResponse swapElements(@PathVariable UUID storeId,
            @Valid @RequestBody ShelfDtos.SwapRequest request) {
        features.require(storeId);
        return service.swapElements(storeId, request.first(), request.second());
    }

    @PostMapping("/shelves/swap")
    @PreAuthorize(VIEW)
    public ShelfDtos.ShelfSwap swapShelves(@PathVariable UUID storeId,
            @Valid @RequestBody ShelfDtos.SwapRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return service.swapShelves(storeId, request.first(), request.second(), principal.getId());
    }

    @GetMapping("/locations")
    @PreAuthorize(ANY_VIEW)
    public List<ShelfDtos.Location> locations(@PathVariable UUID storeId, @RequestParam String itm8) {
        features.require(storeId);
        return service.locations(storeId, itm8);
    }
}
