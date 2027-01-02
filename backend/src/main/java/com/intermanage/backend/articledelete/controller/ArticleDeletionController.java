package com.intermanage.backend.articledelete.controller;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.articledelete.dto.ArticleDeletionCreateRequest;
import com.intermanage.backend.articledelete.dto.ArticleDeletionResponse;
import com.intermanage.backend.articledelete.service.ArticleDeletionService;
import com.intermanage.backend.auth.security.AppUserPrincipal;

import jakarta.validation.Valid;

/** Usunięcie artykułów z asystenta AI. Stan zlecenia jest przy propozycji w rozmowie, więc osobnego odczytu nie ma. */
@RestController
@RequestMapping("/api/stores/{storeId}/article-deletions")
@PreAuthorize("hasAuthority('ARTICLE_CHANGES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class ArticleDeletionController {

    private final ArticleDeletionService service;

    public ArticleDeletionController(ArticleDeletionService service) {
        this.service = service;
    }

    @PostMapping
    public ArticleDeletionResponse create(@PathVariable UUID storeId,
            @Valid @RequestBody ArticleDeletionCreateRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @PostMapping("/{id}/retry")
    public ArticleDeletionResponse retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.retry(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/cancel")
    public ArticleDeletionResponse cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    public ArticleDeletionResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }
}
