package com.intermanage.backend.promotion.controller;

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
import com.intermanage.backend.promotion.dto.EndingPromotions;
import com.intermanage.backend.promotion.dto.PromotionRemovalRequest;
import com.intermanage.backend.promotion.service.EndingPromotionService;

import jakarta.validation.Valid;

/** Kończące się promocje i oznaczenie „zdjęte” (praca na sali, uprawnienie jak karta artykułu). */
@RestController
@RequestMapping("/api/stores/{storeId}/ending-promotions")
@PreAuthorize(Access.ARTICLE_STATS)
public class EndingPromotionController {

    private final EndingPromotionService service;

    public EndingPromotionController(EndingPromotionService service) {
        this.service = service;
    }

    @GetMapping
    public EndingPromotions list(@PathVariable UUID storeId) {
        return service.list(storeId);
    }

    @PostMapping("/removals")
    public EndingPromotions.Removal remove(@PathVariable UUID storeId,
            @Valid @RequestBody PromotionRemovalRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.remove(storeId, request, principal.getId());
    }

    @DeleteMapping("/removals/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void cancel(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.cancel(storeId, id, principal.getId());
    }
}
