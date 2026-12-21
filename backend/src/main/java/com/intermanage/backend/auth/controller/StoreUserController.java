package com.intermanage.backend.auth.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.dto.StoreUserResponse;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.auth.service.StoreUserService;

/** Użytkownicy sklepu (uprawnienie „Zakładanie kont”); zakładanie kont idzie przez Pracowników ({@code /staff}). */
@RestController
@RequestMapping("/api/stores/{storeId}/users")
public class StoreUserController {

    private final StoreUserService service;

    public StoreUserController(StoreUserService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize("hasAuthority('ACCOUNTS:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public List<StoreUserResponse> list(@PathVariable UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.list(storeId, principal.getId());
    }
}
