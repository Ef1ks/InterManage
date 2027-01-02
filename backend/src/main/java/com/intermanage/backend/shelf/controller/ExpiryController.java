package com.intermanage.backend.shelf.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.shelf.dto.ShelfDtos;
import com.intermanage.backend.shelf.entity.BatchSource;
import com.intermanage.backend.shelf.service.ExpiryService;
import com.intermanage.backend.shelf.service.ShelfFeatureService;
import com.intermanage.backend.shelf.service.ShelfRoundService;

import jakarta.validation.Valid;

/** Partie z datami ważności, dni alertu i obchody na kolektor. */
@RestController
@RequestMapping("/api/stores/{storeId}/shelf-map")
public class ExpiryController {

    private final ShelfFeatureService features;
    private final ExpiryService expiry;
    private final ShelfRoundService rounds;

    public ExpiryController(ShelfFeatureService features, ExpiryService expiry, ShelfRoundService rounds) {
        this.features = features;
        this.expiry = expiry;
        this.rounds = rounds;
    }

    @GetMapping("/batches")
    @PreAuthorize(ShelfMapController.EXPIRY)
    public ShelfDtos.BatchList batches(@PathVariable UUID storeId,
            @RequestParam(defaultValue = "false") boolean closed) {
        features.require(storeId);
        return closed ? expiry.closed(storeId) : expiry.open(storeId);
    }

    @GetMapping("/batches/check")
    @PreAuthorize(ShelfMapController.EXPIRY)
    public ShelfDtos.BatchCheck check(@PathVariable UUID storeId, @RequestParam String itm8) {
        features.require(storeId);
        return expiry.check(storeId, itm8);
    }

    @PostMapping("/batches")
    @PreAuthorize(ShelfMapController.EXPIRY)
    public ShelfDtos.CreatedBatch create(@PathVariable UUID storeId,
            @Valid @RequestBody ShelfDtos.NewBatchRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return expiry.create(storeId, request, BatchSource.WEB, ExpiryService.Actor.user(principal.getId()));
    }

    @PostMapping("/batches/{id}/actions")
    @PreAuthorize(ShelfMapController.EXPIRY)
    public ShelfDtos.BatchItem act(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody ShelfDtos.BatchActionRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return expiry.act(storeId, id, request, ExpiryService.Actor.user(principal.getId()));
    }

    @PostMapping("/batches/{id}/revert")
    @PreAuthorize(ShelfMapController.EXPIRY)
    public ShelfDtos.BatchItem revert(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return expiry.revert(storeId, id, principal.getId());
    }

    @GetMapping("/batches/{id}/movements")
    @PreAuthorize(ShelfMapController.EXPIRY)
    public List<ShelfDtos.Movement> movements(@PathVariable UUID storeId, @PathVariable UUID id) {
        features.require(storeId);
        return expiry.movements(storeId, id);
    }

    // --- Dni alertu ---

    @GetMapping("/alert-rules")
    @PreAuthorize(ShelfMapController.ANY_VIEW)
    public ShelfDtos.AlertRules rules(@PathVariable UUID storeId) {
        features.require(storeId);
        return expiry.alertRules(storeId);
    }

    @PutMapping("/alert-rules/default")
    @PreAuthorize(ShelfMapController.EDIT)
    public ShelfDtos.AlertRules setDefault(@PathVariable UUID storeId,
            @Valid @RequestBody ShelfDtos.DefaultDaysRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return expiry.setDefaultDays(storeId, request.days(), principal.getId());
    }

    @PostMapping("/alert-rules")
    @PreAuthorize(ShelfMapController.EDIT)
    public ShelfDtos.AlertRules addRule(@PathVariable UUID storeId,
            @Valid @RequestBody ShelfDtos.AlertRuleRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return expiry.addRule(storeId, request, principal.getId());
    }

    @DeleteMapping("/alert-rules/{id}")
    @PreAuthorize(ShelfMapController.EDIT)
    public ShelfDtos.AlertRules deleteRule(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return expiry.deleteRule(storeId, id, principal.getId());
    }

    @PostMapping("/alert-rules/{id}/restore")
    @PreAuthorize(ShelfMapController.EDIT)
    public ShelfDtos.AlertRules restoreRule(@PathVariable UUID storeId, @PathVariable UUID id) {
        features.require(storeId);
        return expiry.restoreRule(storeId, id);
    }

    // --- Obchody ---

    @GetMapping("/collectors")
    @PreAuthorize(ShelfMapController.ROUNDS)
    public List<ShelfDtos.CollectorOption> collectors(@PathVariable UUID storeId) {
        features.require(storeId);
        return rounds.collectors(storeId);
    }

    @GetMapping("/rounds")
    @PreAuthorize(ShelfMapController.ROUNDS)
    public List<ShelfDtos.RoundResponse> rounds(@PathVariable UUID storeId) {
        features.require(storeId);
        return rounds.list(storeId);
    }

    @PostMapping("/rounds")
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(ShelfMapController.ROUNDS)
    public ShelfDtos.RoundResponse createRound(@PathVariable UUID storeId,
            @Valid @RequestBody ShelfDtos.RoundRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return rounds.create(storeId, request, principal.getId());
    }

    @GetMapping("/rounds/{id}/lines")
    @PreAuthorize(ShelfMapController.ROUNDS)
    public List<ShelfDtos.RoundLine> roundLines(@PathVariable UUID storeId, @PathVariable UUID id) {
        features.require(storeId);
        return rounds.lines(storeId, id);
    }

    @DeleteMapping("/rounds/{id}")
    @PreAuthorize(ShelfMapController.ROUNDS)
    public ShelfDtos.RoundResponse cancelRound(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        features.require(storeId);
        return rounds.cancel(storeId, id, principal.getId());
    }

    @PostMapping("/rounds/{id}/restore")
    @PreAuthorize(ShelfMapController.ROUNDS)
    public ShelfDtos.RoundResponse restoreRound(@PathVariable UUID storeId, @PathVariable UUID id) {
        features.require(storeId);
        return rounds.restore(storeId, id);
    }
}
