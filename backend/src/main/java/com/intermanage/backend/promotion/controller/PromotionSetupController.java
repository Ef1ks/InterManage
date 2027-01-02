package com.intermanage.backend.promotion.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.promotion.dto.PromotionInvoiceArticle;
import com.intermanage.backend.promotion.dto.PromotionInvoices;
import com.intermanage.backend.promotion.dto.PromotionPurchases;
import com.intermanage.backend.promotion.dto.PromotionSetupArticle;
import com.intermanage.backend.promotion.service.PromotionInvoiceService;
import com.intermanage.backend.promotion.service.PromotionSetupService;

/** Ustawianie promocji (uprawnienie jak wprowadzanie danych). */
@RestController
@RequestMapping("/api/stores/{storeId}/promotion-setup")
@PreAuthorize("hasAuthority('PROMO_SETUP:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class PromotionSetupController {

    private final PromotionSetupService service;

    private final PromotionInvoiceService invoices;

    public PromotionSetupController(PromotionSetupService service, PromotionInvoiceService invoices) {
        this.service = service;
        this.invoices = invoices;
    }

    /** Artykuły dla wpisanych kodów ({@code ?code=…&code=…}). */
    @GetMapping("/articles")
    @PreAuthorize("hasAuthority('DATA_TOOLS:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public List<PromotionSetupArticle> articles(@PathVariable UUID storeId, @RequestParam List<String> code) {
        return service.articles(storeId, code);
    }

    /** Kilkanaście najnowszych faktur z KSeF pasujących do dostawcy, kwoty, numeru albo produktu na fakturze. */
    @GetMapping("/invoices")
    public PromotionInvoices invoices(@PathVariable UUID storeId, @RequestParam(required = false) String query,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return invoices.search(storeId, principal.getId(), query);
    }

    /** Artykuły faktury z ceną z niej i średnią z dostaw. */
    @GetMapping("/invoices/{invoiceId}")
    public List<PromotionInvoiceArticle> invoice(@PathVariable UUID storeId, @PathVariable UUID invoiceId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return invoices.articles(storeId, principal.getId(), invoiceId);
    }

    /** Ceny zakupu z tabeli wprowadzania danych za sztukę (bez zapisu). */
    @PostMapping("/piece-prices")
    public List<PromotionPurchases.Piece> piecePrices(@PathVariable UUID storeId,
            @Valid @RequestBody PromotionPurchases request) {
        return invoices.pieces(storeId, request.items());
    }
}
