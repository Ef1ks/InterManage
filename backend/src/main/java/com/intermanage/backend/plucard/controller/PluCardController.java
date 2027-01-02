package com.intermanage.backend.plucard.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.plucard.dto.PluCardResponse;
import com.intermanage.backend.plucard.dto.PluCardUpdateRequest;
import com.intermanage.backend.plucard.service.PluCardService;

import jakarta.validation.Valid;

/**
 * Karta PLU ze zdjęcia etykiety (telefon): odczyt AI i makro na komputerze sklepu. Narzędzie Wprowadzania danych, więc
 * {@code DATA_ENTRY}; odczyt zdjęcia i zlecenie makra kosztują, stąd EDIT.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/plu-cards")
public class PluCardController {

    private static final String STORE = " and @storeAccess.canAccess(authentication, #storeId)";
    private static final String VIEW = "hasAuthority('DATA_TOOLS:VIEW')" + STORE;
    private static final String EDIT = "hasAuthority('ARTICLE_CHANGES:VIEW')" + STORE;

    private final PluCardService service;

    public PluCardController(PluCardService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public List<PluCardResponse> recent(@PathVariable UUID storeId) {
        return service.recent(storeId);
    }

    /**
     * Artykuły wagowe (kod 24) po nazwie, marce, EAN-ie albo ITM8, gdy propozycje AI nie pasują; marka zgodna
     * z {@code producer} (producent z karty) na górze.
     */
    @GetMapping("/articles")
    @PreAuthorize(VIEW)
    public List<PluCardResponse.PluCardArticle> articles(@PathVariable UUID storeId,
            @RequestParam(defaultValue = "") String query, @RequestParam(required = false) String producer) {
        return service.search(storeId, query, producer);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    public PluCardResponse get(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.get(storeId, id);
    }

    @PostMapping("/scan")
    @PreAuthorize(EDIT)
    public PluCardResponse scan(@PathVariable UUID storeId, @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.scan(storeId, file, principal.getId());
    }

    @PutMapping("/{id}")
    @PreAuthorize(EDIT)
    public PluCardResponse confirm(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody PluCardUpdateRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.confirm(storeId, id, request, principal.getId());
    }

    @PostMapping("/{id}/cancel")
    @PreAuthorize(EDIT)
    public PluCardResponse cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(EDIT)
    public PluCardResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }
}
