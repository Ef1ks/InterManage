package com.intermanage.backend.stocktransfer.controller;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.stocktransfer.dto.StockTransferCreateRequest;
import com.intermanage.backend.stocktransfer.dto.StockTransferResolveRequest;
import com.intermanage.backend.stocktransfer.dto.StockTransferResponse;
import com.intermanage.backend.stocktransfer.service.StockTransferService;

import jakarta.validation.Valid;

/** Przeniesienie stanu między artykułami z asystenta AI. Stan zlecenia jest przy propozycji w rozmowie. */
@RestController
@RequestMapping("/api/stores/{storeId}/stock-transfers")
@PreAuthorize("hasAuthority('ARTICLE_CHANGES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class StockTransferController {

    private final StockTransferService service;

    public StockTransferController(StockTransferService service) {
        this.service = service;
    }

    @PostMapping
    public StockTransferResponse create(@PathVariable UUID storeId,
            @Valid @RequestBody StockTransferCreateRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @PostMapping("/{id}/retry")
    public StockTransferResponse retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.retry(storeId, id, principal.getId());
    }

    /** Osoba sprawdziła w Mercalys, czy stan pary jest przeniesiony. */
    @PostMapping("/{id}/lines/{lineId}/resolve")
    public StockTransferResponse resolve(@PathVariable UUID storeId, @PathVariable UUID id, @PathVariable UUID lineId,
            @Valid @RequestBody StockTransferResolveRequest request) {
        return service.resolve(storeId, id, lineId, request.moved());
    }

    @PostMapping("/{id}/cancel")
    public StockTransferResponse cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    public StockTransferResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }
}
