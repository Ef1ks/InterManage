package com.intermanage.backend.supplier.controller;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.supplier.dto.SupplierNipChanges;
import com.intermanage.backend.supplier.dto.SupplierNipLinkRequest;
import com.intermanage.backend.supplier.service.SupplierNipChangeService;

import jakarta.validation.Valid;

/** Propozycje zmiany NIP-u dostawcy w module Dostawcy i decyzje o nich (wspólne dla sklepów firmy). */
@RestController
@RequestMapping("/api/stores/{storeId}/suppliers/nip-changes")
public class SupplierNipChangeController {

    private static final String STORE = " and @storeAccess.canAccess(authentication, #storeId)";
    private static final String VIEW = "hasAuthority('SUPPLIERS:VIEW')" + STORE;
    private static final String EDIT = "hasAuthority('SUPPLIERS:EDIT')" + STORE;

    private final SupplierNipChangeService service;

    public SupplierNipChangeController(SupplierNipChangeService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public SupplierNipChanges changes(@PathVariable UUID storeId) {
        return service.changes(storeId);
    }

    @PostMapping
    @PreAuthorize(EDIT)
    public SupplierNipChanges decide(@PathVariable UUID storeId, @Valid @RequestBody SupplierNipLinkRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.decide(storeId, request, principal.getId());
    }

    /** Cofnięcie decyzji (znacznik). */
    @DeleteMapping("/{id}")
    @PreAuthorize(EDIT)
    public SupplierNipChanges delete(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.delete(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(EDIT)
    public SupplierNipChanges restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }
}
