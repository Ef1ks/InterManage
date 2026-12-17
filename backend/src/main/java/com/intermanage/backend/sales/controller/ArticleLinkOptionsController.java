package com.intermanage.backend.sales.controller;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.sales.dto.ArticleLinkOptions;
import com.intermanage.backend.sales.service.ArticleLinkOptionsService;

/** Okno łączenia artykułów w raportach kilku sklepów; zmiany zapisuje {@code .../article-links}. */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/link-options")
@PreAuthorize("hasAuthority('SALES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class ArticleLinkOptionsController {

    private final ArticleLinkOptionsService service;

    public ArticleLinkOptionsController(ArticleLinkOptionsService service) {
        this.service = service;
    }

    /** {@code source} i {@code itm8}: artykuł wiersza, {@code stores}: sklepy raportu, okres jak w raporcie. */
    @GetMapping
    public ArticleLinkOptions options(@PathVariable UUID storeId, @RequestParam UUID source,
            @RequestParam String itm8, @RequestParam List<UUID> stores, @RequestParam LocalDate from,
            @RequestParam LocalDate to, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.options(storeId, principal.getId(), source, itm8, stores, from, to);
    }
}
