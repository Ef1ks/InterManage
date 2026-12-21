package com.intermanage.backend.portal.controller;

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

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.portal.dto.PortalSettingsRequest;
import com.intermanage.backend.portal.dto.PortalSettingsResponse;
import com.intermanage.backend.portal.entity.PortalTaskKind;
import com.intermanage.backend.portal.service.PortalService;

import jakarta.validation.Valid;

/**
 * Pobieranie raportów ze stron WWW portalu przez agenta sklepu (Ustawienia sklepu → Agent sklepu): logowanie sklepu
 * do portalu, ostatnie sprawdzenia i „Sprawdź teraz”. Jak inne ustawienia agenta: odczyt {@code STORE_AGENT:VIEW},
 * zmiany {@code STORE_AGENT:EDIT}.
 *
 * <pre>
 * GET  /api/stores/{storeId}/portal                 stan (bez hasła) i 20 ostatnich sprawdzeń
 * PUT  /api/stores/{storeId}/portal                 {login, password, enabled, sowaLogin, sowaPassword}; puste hasło
 *                                                   zostawia zapisane
 * POST /api/stores/{storeId}/portal/check/{kind}    sprawdzenie od razu (INCIDENTS, LOYALTY, PRICE_MAINTENANCE,
 *                                                   PRODUCE_LEAFLETS)
 * </pre>
 */
@RestController
@RequestMapping("/api/stores/{storeId}/portal")
public class PortalController {

    private static final String VIEW = "hasAuthority('STORE_AGENT:VIEW') and " + Access.STORE;
    private static final String EDIT = "hasAuthority('STORE_AGENT:EDIT') and " + Access.STORE;

    private final PortalService portal;

    public PortalController(PortalService portal) {
        this.portal = portal;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public PortalSettingsResponse settings(@PathVariable UUID storeId) {
        return portal.settings(storeId);
    }

    @PutMapping
    @PreAuthorize(EDIT)
    public PortalSettingsResponse save(@PathVariable UUID storeId, @Valid @RequestBody PortalSettingsRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return portal.save(storeId, request, principal.getId());
    }

    @PostMapping("/check/{kind}")
    @PreAuthorize(EDIT)
    public PortalSettingsResponse check(@PathVariable UUID storeId, @PathVariable PortalTaskKind kind) {
        return portal.checkNow(storeId, kind);
    }
}
