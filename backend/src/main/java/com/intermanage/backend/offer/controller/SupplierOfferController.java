package com.intermanage.backend.offer.controller;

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

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.offer.dto.InboxFetchResponse;
import com.intermanage.backend.offer.dto.OfferSenderRequest;
import com.intermanage.backend.offer.dto.OfferSenderResponse;
import com.intermanage.backend.offer.dto.SupplierOfferListResponse;
import com.intermanage.backend.offer.dto.SupplierOfferResponse;
import com.intermanage.backend.offer.service.OfferSenderService;
import com.intermanage.backend.offer.service.SupplierOfferService;

import jakarta.validation.Valid;

/**
 * Oferty hurtowni z maili na skrzynkę ofert i lista hurtowni, od których je wczytujemy. Oferty i lista są wspólne dla
 * firmy, ale pod sklepem, bo pozycje łączą się z jego kartoteką.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/supplier-offers")
public class SupplierOfferController {

    private static final String VIEW =
            "hasAuthority('SUPPLIER_OFFERS:VIEW') and @storeAccess.canAccess(authentication, #storeId)";
    private static final String EDIT =
            "hasAuthority('SUPPLIER_OFFERS:EDIT') and @storeAccess.canAccess(authentication, #storeId)";

    private final SupplierOfferService service;
    private final OfferSenderService senders;

    public SupplierOfferController(SupplierOfferService service, OfferSenderService senders) {
        this.service = service;
        this.senders = senders;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public SupplierOfferListResponse list(@PathVariable UUID storeId) {
        return service.list();
    }

    @GetMapping("/{offerId}")
    @PreAuthorize(VIEW)
    public SupplierOfferResponse offer(@PathVariable UUID storeId, @PathVariable UUID offerId) {
        return service.offer(storeId, offerId);
    }

    /** Wymuszone odświeżenie: sprawdza skrzynkę od razu, także gdy dzisiejsze oferty już są. */
    @PostMapping("/fetch")
    @PreAuthorize(EDIT)
    public InboxFetchResponse fetch(@PathVariable UUID storeId) {
        return service.fetch();
    }

    @PostMapping("/senders")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.CREATED)
    public OfferSenderResponse addSender(@PathVariable UUID storeId, @Valid @RequestBody OfferSenderRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return senders.create(request, principal.getId());
    }

    @DeleteMapping("/senders/{senderId}")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteSender(@PathVariable UUID storeId, @PathVariable UUID senderId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        senders.delete(senderId, principal.getId());
    }

    @PostMapping("/senders/{senderId}/restore")
    @PreAuthorize(EDIT)
    public OfferSenderResponse restoreSender(@PathVariable UUID storeId, @PathVariable UUID senderId) {
        return senders.restore(senderId);
    }
}
