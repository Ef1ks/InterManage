package com.intermanage.backend.staff.controller;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.staff.dto.StaffTreeOfferRequest;
import com.intermanage.backend.staff.dto.StaffTreeRequest;
import com.intermanage.backend.staff.dto.StaffTreeResponse;
import com.intermanage.backend.staff.dto.TeamNowResponse;
import com.intermanage.backend.staff.service.StaffTreeService;
import com.intermanage.backend.staff.service.TeamNowService;

import jakarta.validation.Valid;

/** Drzewo zespołu, przesyłanie jego schematu i Aktualnie w pracy. */
@RestController
@RequestMapping("/api/stores/{storeId}/staff")
public class StaffTreeController {

    private static final String VIEW = "hasAuthority('STAFF:VIEW') and " + Access.STORE;
    private static final String EDIT = "hasAuthority('STAFF:EDIT') and " + Access.STORE;
    /** Liderzy i telefony: od Zastępcy kierownika wzwyż, bez osobnej kategorii narzędzi. */
    private static final String TEAM = Access.STORE + " and @storeRankCheck.seesTeam(principal.id, #storeId)";

    private final StaffTreeService tree;
    private final TeamNowService team;

    public StaffTreeController(StaffTreeService tree, TeamNowService team) {
        this.tree = tree;
        this.team = team;
    }

    @GetMapping("/team-now")
    @PreAuthorize(TEAM)
    public TeamNowResponse now(@PathVariable UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return team.now(storeId, principal);
    }

    @GetMapping("/tree")
    @PreAuthorize(VIEW)
    public StaffTreeResponse tree(@PathVariable UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return tree.tree(storeId, principal);
    }

    @PutMapping("/tree")
    @PreAuthorize(EDIT)
    public StaffTreeResponse save(@PathVariable UUID storeId, @Valid @RequestBody StaffTreeRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return tree.save(storeId, request, principal);
    }

    @PostMapping("/tree-offers")
    @PreAuthorize(Access.STORE_ADMIN)
    public StaffTreeResponse offer(@PathVariable UUID storeId, @Valid @RequestBody StaffTreeOfferRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return tree.offer(storeId, request, principal);
    }

    /** Przyjmuje, odrzuca i cofa przyjęcie Kierownik albo osoba wyżej (sprawdza serwis). */
    @PostMapping("/tree-offers/{offerId}/accept")
    @PreAuthorize(VIEW)
    public StaffTreeResponse accept(@PathVariable UUID storeId, @PathVariable UUID offerId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return tree.accept(storeId, offerId, principal);
    }

    @PostMapping("/tree-offers/{offerId}/reject")
    @PreAuthorize(VIEW)
    public StaffTreeResponse reject(@PathVariable UUID storeId, @PathVariable UUID offerId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return tree.reject(storeId, offerId, principal);
    }

    @PostMapping("/tree-offers/{offerId}/undo")
    @PreAuthorize(VIEW)
    public StaffTreeResponse undo(@PathVariable UUID storeId, @PathVariable UUID offerId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return tree.undo(storeId, offerId, principal);
    }

    @DeleteMapping("/tree-offers/{offerId}")
    @PreAuthorize(Access.STORE_ADMIN)
    public StaffTreeResponse cancel(@PathVariable UUID storeId, @PathVariable UUID offerId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return tree.cancel(storeId, offerId, principal);
    }
}
