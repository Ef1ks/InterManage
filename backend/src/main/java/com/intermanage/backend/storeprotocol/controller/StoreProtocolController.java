package com.intermanage.backend.storeprotocol.controller;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.storeprotocol.dto.StoreProtocolCreateRequest;
import com.intermanage.backend.storeprotocol.dto.StoreProtocolResponse;
import com.intermanage.backend.storeprotocol.service.StoreProtocolService;

import jakarta.validation.Valid;

/**
 * Protokoły z asystenta AI. Wystarcza VIEW, jak przy protokole robionym na stronie Protokoły: to codzienna praca
 * działów. Stan zlecenia jest przy propozycji w rozmowie, więc osobnego odczytu nie ma.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/store-protocols")
@PreAuthorize("hasAnyAuthority('DATA_ENTRY:VIEW', 'PROTOCOL_ENTRY:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class StoreProtocolController {

    private final StoreProtocolService service;

    public StoreProtocolController(StoreProtocolService service) {
        this.service = service;
    }

    @PostMapping
    public StoreProtocolResponse create(@PathVariable UUID storeId,
            @Valid @RequestBody StoreProtocolCreateRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal);
    }

    @PostMapping("/{id}/retry")
    public StoreProtocolResponse retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.retry(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/cancel")
    public StoreProtocolResponse cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    public StoreProtocolResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }
}
