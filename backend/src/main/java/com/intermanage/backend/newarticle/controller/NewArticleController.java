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

/**
 * Zakładanie kartoteki towaru bez faktury, z kaucją albo kodem PLU: z propozycji asystenta (DATA_ENTRY) albo nowego
 * wyrobu z kalkulatora cen (wystarcza DELI_PRICES, ale tylko do zleceń z kalkulacji).
 */
@RestController
@RequestMapping("/api/stores/{storeId}/new-articles")
public class NewArticleController {

    private static final String VIEW = "hasAuthority('DATA_TOOLS:VIEW') and " + Access.STORE;

    private static final String LIST = "(hasAuthority('DATA_TOOLS:VIEW')"
            + " or hasAuthority('DELI_PRICES:VIEW') and #calculationId != null) and " + Access.STORE;
    private static final String EDIT_REQUEST = "(hasAuthority('ARTICLE_CHANGES:VIEW')"
            + " or hasAuthority('DELI_PRICES:EDIT') and #request.calculationId() != null) and " + Access.STORE;
    private static final String EDIT_ORDER = "(hasAuthority('ARTICLE_CHANGES:VIEW') or hasAuthority('DELI_PRICES:EDIT')"
            + " and @newArticleService.fromCalculation(#storeId, #id)) and " + Access.STORE;

    private final NewArticleService service;
    private final NewArticleDraftService drafts;

    public NewArticleController(NewArticleService service, NewArticleDraftService drafts) {
        this.service = service;
        this.drafts = drafts;
    }

    /** {@code calculationId}: tylko zlecenie tej kalkulacji (najwyżej jedno). */
    @GetMapping
    @PreAuthorize(LIST)
    public List<NewArticleResponse> list(@PathVariable UUID storeId,
            @RequestParam(required = false) UUID calculationId) {
        return calculationId == null ? service.list(storeId) : service.forCalculation(storeId, calculationId);
    }

    /** Wypełniony formularz; EDIT, bo propozycja AI kosztuje. */
    @PostMapping("/draft")
    @PreAuthorize(EDIT_REQUEST)
    public NewArticleDraft draft(@PathVariable UUID storeId, @Valid @RequestBody NewArticleDraftRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return drafts.draft(storeId, principal, request);
    }

    @GetMapping("/price")
    @PreAuthorize(VIEW)
    public NewArticlePrice price(@PathVariable UUID storeId, @RequestParam(required = false) UUID supplierId,
            @RequestParam String subfamily, @RequestParam BigDecimal unitNet, @RequestParam BigDecimal vat,
            @RequestParam(required = false) String name) {
        return new NewArticlePrice(drafts.price(storeId, supplierId, subfamily, unitNet, vat, name));
    }

    @PostMapping
    @PreAuthorize(EDIT_REQUEST)
    @ResponseStatus(HttpStatus.CREATED)
    public NewArticleResponse create(@PathVariable UUID storeId, @Valid @RequestBody NewArticleRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @PostMapping("/{id}/retry")
    @PreAuthorize(EDIT_ORDER)
    public NewArticleResponse retry(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.retry(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/confirm")
    @PreAuthorize(EDIT_ORDER)
    public NewArticleResponse confirm(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.confirm(storeId, id, principal.getId());
    }

    @DeleteMapping("/{id}")
    @PreAuthorize(EDIT_ORDER)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(EDIT_ORDER)
    public NewArticleResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }
}
