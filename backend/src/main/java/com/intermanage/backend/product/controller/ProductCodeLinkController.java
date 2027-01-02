package com.intermanage.backend.product.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.product.dto.CodeLinkArticleDraft;
import com.intermanage.backend.product.dto.CodeLinkArticleRequest;
import com.intermanage.backend.product.dto.ProductCodeLinkBatchRequest;
import com.intermanage.backend.product.dto.ProductCodeLinkRequest;
import com.intermanage.backend.product.dto.ProductCodeLinkResponse;
import com.intermanage.backend.product.dto.ProductCodeLinkRetryRequest;
import com.intermanage.backend.product.service.ProductCodeLinkMacroService;
import com.intermanage.backend.product.service.ProductCodeLinkService;

import jakarta.validation.Valid;

/**
 * Kody EAN do dopięcia artykułom w Mercalys: lista, zatwierdzenie (od razu makro dopięcia), ponowienie, oznaczenie jako
 * dopięte, anulowanie i założenie artykułu, którego karty w Mercalys nie było.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/product-code-links")
public class ProductCodeLinkController {

    private static final String VIEW = "hasAuthority('DATA_TOOLS:VIEW') and " + Access.STORE;
    private static final String EDIT = "hasAuthority('ARTICLE_CHANGES:VIEW') and " + Access.STORE;

    private final ProductCodeLinkService service;
    private final ProductCodeLinkMacroService macro;

    public ProductCodeLinkController(ProductCodeLinkService service, ProductCodeLinkMacroService macro) {
        this.service = service;
        this.macro = macro;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public List<ProductCodeLinkResponse> list(@PathVariable UUID storeId) {
        return service.list(storeId);
    }

    @PostMapping
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.CREATED)
    public ProductCodeLinkResponse create(@PathVariable UUID storeId,
            @Valid @RequestBody ProductCodeLinkRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return macro.create(storeId, request.itm8(), request.ean(), Boolean.TRUE.equals(request.noDeposit()),
                principal.getId());
    }

    @PostMapping("/batch")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.CREATED)
    public List<ProductCodeLinkResponse> createAll(@PathVariable UUID storeId,
            @Valid @RequestBody ProductCodeLinkBatchRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macro.createAll(storeId, request.codes(), principal.getId());
    }

    @PostMapping("/retry")
    @PreAuthorize(EDIT)
    public List<ProductCodeLinkResponse> retryAll(@PathVariable UUID storeId,
            @Valid @RequestBody ProductCodeLinkRetryRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macro.retryAll(storeId, request.ids(), principal.getId());
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize(EDIT)
    public ProductCodeLinkResponse retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return macro.retry(storeId, id, principal.getId());
    }

    @GetMapping("/{id}/article")
    @PreAuthorize(EDIT)
    public CodeLinkArticleDraft articleDraft(@PathVariable UUID storeId, @PathVariable UUID id) {
        return macro.articleDraft(storeId, id);
    }

    @PostMapping("/{id}/article")
    @PreAuthorize(EDIT)
    public ProductCodeLinkResponse createArticle(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody CodeLinkArticleRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return macro.createArticle(storeId, id, request, principal.getId());
    }

    @PostMapping("/{id}/done")
    @PreAuthorize(EDIT)
    public ProductCodeLinkResponse done(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.markDone(storeId, id, principal.getId());
    }

    @DeleteMapping("/{id}/done")
    @PreAuthorize(EDIT)
    public ProductCodeLinkResponse waiting(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.markWaiting(storeId, id);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(EDIT)
    public ProductCodeLinkResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }
}
