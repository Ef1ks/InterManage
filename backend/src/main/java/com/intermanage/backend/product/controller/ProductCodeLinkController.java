package com.intermanage.backend.product.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.product.dto.ProductCodeLinkRequest;
import com.intermanage.backend.product.dto.ProductCodeLinkResponse;
import com.intermanage.backend.product.service.ProductCodeLinkService;

import jakarta.validation.Valid;

/** Kody EAN do dopięcia artykułom w Mercalys: lista, zatwierdzenie, oznaczenie jako dopięte, anulowanie. */
@RestController
@RequestMapping("/api/stores/{storeId}/product-code-links")
public class ProductCodeLinkController {

    private static final String VIEW = "hasAuthority('DATA_ENTRY:VIEW') and " + Access.STORE;
    private static final String EDIT = "hasAuthority('DATA_ENTRY:EDIT') and " + Access.STORE;

    private final ProductCodeLinkService service;

    public ProductCodeLinkController(ProductCodeLinkService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public List<ProductCodeLinkResponse> list(@PathVariable UUID storeId) {
        return service.list(storeId);
    }

    @PostMapping
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.CREATED)
    public ProductCodeLinkResponse create(@PathVariable UUID storeId,
            @Valid @RequestBody ProductCodeLinkRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request.itm8(), request.ean(), principal.getId());
    }

    @PostMapping("/{id}/done")
    @PreAuthorize(EDIT)
    public ProductCodeLinkResponse done(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.markDone(storeId, id, principal.getId());
    }

    @DeleteMapping("/{id}/done")
    @PreAuthorize(EDIT)
    public ProductCodeLinkResponse waiting(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.markWaiting(storeId, id);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(EDIT)
    public ProductCodeLinkResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }
}
