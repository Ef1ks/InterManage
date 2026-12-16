package com.intermanage.backend.newarticle.controller;

import java.math.BigDecimal;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.newarticle.dto.NewArticleDraft;
import com.intermanage.backend.newarticle.dto.NewArticleDraftRequest;
import com.intermanage.backend.newarticle.dto.NewArticlePrice;
import com.intermanage.backend.newarticle.dto.NewArticleRequest;
import com.intermanage.backend.newarticle.dto.NewArticleResponse;
import com.intermanage.backend.newarticle.service.NewArticleDraftService;
import com.intermanage.backend.newarticle.service.NewArticleService;

import jakarta.validation.Valid;

/** Zakładanie kartoteki towaru bez faktury, z kaucją albo kodem PLU (propozycja asystenta). */
@RestController
@RequestMapping("/api/stores/{storeId}/new-articles")
public class NewArticleController {

    private static final String VIEW = "hasAuthority('DATA_ENTRY:VIEW') and " + Access.STORE;
    private static final String EDIT = "hasAuthority('DATA_ENTRY:EDIT') and " + Access.STORE;

    private final NewArticleService service;
    private final NewArticleDraftService drafts;

    public NewArticleController(NewArticleService service, NewArticleDraftService drafts) {
        this.service = service;
        this.drafts = drafts;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public List<NewArticleResponse> list(@PathVariable UUID storeId) {
        return service.list(storeId);
    }

    /** Wypełniony formularz; EDIT, bo propozycja AI kosztuje. */
    @PostMapping("/draft")
    @PreAuthorize(EDIT)
    public NewArticleDraft draft(@PathVariable UUID storeId, @Valid @RequestBody NewArticleDraftRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return drafts.draft(storeId, principal, request);
    }

    @GetMapping("/price")
    @PreAuthorize(VIEW)
    public NewArticlePrice price(@PathVariable UUID storeId, @RequestParam(required = false) UUID supplierId,
            @RequestParam String subfamily, @RequestParam BigDecimal unitNet, @RequestParam BigDecimal vat) {
        return new NewArticlePrice(drafts.price(storeId, supplierId, subfamily, unitNet, vat));
    }

    @PostMapping
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.CREATED)
    public NewArticleResponse create(@PathVariable UUID storeId, @Valid @RequestBody NewArticleRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize(EDIT)
    public NewArticleResponse retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.retry(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize(EDIT)
    public NewArticleResponse confirm(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.confirm(storeId, id, principal.getId());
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
    public NewArticleResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }
}
