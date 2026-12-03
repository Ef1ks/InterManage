package com.intermanage.backend.mea.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.mea.dto.MeaEmeaImportResponse;
import com.intermanage.backend.mea.dto.MeaEmeaImportStart;
import com.intermanage.backend.mea.dto.MeaEmeaOrdersRequest;
import com.intermanage.backend.mea.service.MeaEmeaImportService;

import jakarta.validation.Valid;

/**
 * Historia zamówień z eMEA (jednorazowo przy przejściu sklepu na aplikację): przeglądarka zaczyna wczytanie i wysyła
 * zamówienia odczytane z mea.db porcjami. Zmienia dane sklepu, więc wymaga DATA_ENTRY:EDIT; listę wczytań widzi
 * każdy, kto pracuje na MEA.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/mea/emea-imports")
public class MeaEmeaImportController {

    private final MeaEmeaImportService service;

    public MeaEmeaImportController(MeaEmeaImportService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('DATA_ENTRY:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public List<MeaEmeaImportResponse> list(@PathVariable UUID storeId) {
        return service.list(storeId);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize("hasAuthority('DATA_ENTRY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public MeaEmeaImportResponse start(@PathVariable UUID storeId, @Valid @RequestBody MeaEmeaImportStart request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.start(storeId, request.fileName(), principal.getId());
    }

    @PostMapping("/{importId}/orders")
    @PreAuthorize("hasAuthority('DATA_ENTRY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public MeaEmeaImportResponse orders(@PathVariable UUID storeId, @PathVariable UUID importId,
            @Valid @RequestBody MeaEmeaOrdersRequest request) {
        return service.add(storeId, importId, request);
    }
}
