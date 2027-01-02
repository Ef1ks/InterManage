package com.intermanage.backend.layout.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.layout.dto.PageLayoutRequest;
import com.intermanage.backend.layout.dto.PageLayoutVersion;
import com.intermanage.backend.layout.service.PageLayoutService;

import jakarta.validation.Valid;

/**
 * Wygląd i nazwy aplikacji. Tylko właściciel, jak całe {@code /api/settings/**}; obowiązujący układ każdy dostaje w
 * {@code /auth/me}. Każda zmiana zwraca historię, pierwsza pozycja to najnowszy zapis.
 */
@RestController
@RequestMapping("/api/settings/page-layouts")
public class PageLayoutController {

    private final PageLayoutService service;

    public PageLayoutController(PageLayoutService service) {
        this.service = service;
    }

    @GetMapping
    public List<PageLayoutVersion> history() {
        return service.history();
    }

    @PostMapping
    public List<PageLayoutVersion> save(@Valid @RequestBody PageLayoutRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.save(request.storeId(), request.content(), principal.getId());
    }

    @PostMapping("/{id}/undo")
    public List<PageLayoutVersion> undo(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.undo(id, principal.getId());
    }
}
