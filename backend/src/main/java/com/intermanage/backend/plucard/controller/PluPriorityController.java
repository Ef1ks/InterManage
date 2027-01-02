package com.intermanage.backend.plucard.controller;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.plucard.dto.PluPriorityReport;
import com.intermanage.backend.plucard.dto.PluPriorityRequest;
import com.intermanage.backend.plucard.service.PluPriorityService;

import jakarta.validation.Valid;

/**
 * PLU na kodzie priorytetowym w rejonach 32 i 33 (Wprowadzanie danych). Makro na komputerze sklepu zleca
 * {@code POST .../agent-macros/plu-priorities}.
 *
 * <pre>
 * GET  /api/stores/{storeId}/plu-priorities           lista artykułów ze stanem zlecenia
 * POST /api/stores/{storeId}/plu-priorities/macro     {itm8s} makro do Mercalys
 * POST /api/stores/{storeId}/plu-priorities/runs      to samo, zrobione ręcznie
 * POST /api/stores/{storeId}/plu-priorities/runs/undo|restore   {ids}
 * PUT  /api/stores/{storeId}/plu-priorities/automatic {enabled} po aktualizacji danych (EDIT)
 * </pre>
 */
@RestController
@RequestMapping("/api/stores/{storeId}/plu-priorities")
public class PluPriorityController {

    private static final String VIEW =
            "hasAuthority('PLU_PRIORITY:VIEW') and @storeAccess.canAccess(authentication, #storeId)";

    private static final String EDIT =
            "hasAuthority('PLU_PRIORITY:EDIT') and @storeAccess.canAccess(authentication, #storeId)";

    private final PluPriorityService service;

    public PluPriorityController(PluPriorityService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public PluPriorityReport report(@PathVariable UUID storeId) {
        return service.report(storeId);
    }

    @PutMapping("/automatic")
    @PreAuthorize(EDIT)
    public PluPriorityReport automatic(@PathVariable UUID storeId,
            @Valid @RequestBody PluPriorityRequest.Automatic request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.setAutomatic(storeId, request.enabled(), principal.getId());
    }

    @PostMapping("/macro")
    @PreAuthorize(VIEW)
    public PluPriorityReport.RunResult macro(@PathVariable UUID storeId,
            @Valid @RequestBody PluPriorityRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.macro(storeId, request, principal.getId());
    }

    @PostMapping("/runs")
    @PreAuthorize(VIEW)
    public PluPriorityReport.RunResult mark(@PathVariable UUID storeId,
            @Valid @RequestBody PluPriorityRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.mark(storeId, request, principal.getId());
    }

    @PostMapping("/runs/undo")
    @PreAuthorize(VIEW)
    public PluPriorityReport undo(@PathVariable UUID storeId, @Valid @RequestBody PluPriorityRequest.Runs request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.undo(storeId, request.ids(), principal.getId());
    }

    @PostMapping("/runs/restore")
    @PreAuthorize(VIEW)
    public PluPriorityReport restore(@PathVariable UUID storeId,
            @Valid @RequestBody PluPriorityRequest.Runs request) {
        return service.restore(storeId, request.ids());
    }
}
