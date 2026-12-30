package com.intermanage.backend.product.controller;

import java.util.UUID;

import org.springframework.web.multipart.MultipartFile;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.product.service.OwnPhotoService;
import com.intermanage.backend.product.dto.ProductPhotoChangeResponse;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.product.dto.ProductListPage;
import com.intermanage.backend.product.dto.ProductListRequest;
import com.intermanage.backend.product.dto.ProductPhotoResponse;
import com.intermanage.backend.product.dto.ProductPriceHistoryResponse;
import com.intermanage.backend.product.service.ProductCatalogService;
import com.intermanage.backend.product.service.ProductPhotoService;

/**
 * Magazyn i produkty: lista artykułów kartoteki i historia cen artykułu. Stan, sprzedaż i dostawy artykułu podaje
 * {@code SalesReportController} (też dla {@code INVENTORY:VIEW}).
 */
@RestController
@RequestMapping("/api/stores/{storeId}/products")
public class ProductCatalogController {

    private final ProductCatalogService service;
    private final ProductPhotoService photos;
    private final OwnPhotoService ownPhotos;

    public ProductCatalogController(ProductCatalogService service, ProductPhotoService photos,
            OwnPhotoService ownPhotos) {
        this.ownPhotos = ownPhotos;
        this.service = service;
        this.photos = photos;
    }

    /**
     * Wyszukiwarka kartoteki to słownik: korzysta z niej każde narzędzie, więc wystarczy dostęp do sklepu. Ceny zakupu
     * (na liście i w filtrach) tylko dla tych, którzy widzą kartę artykułu.
     */
    @GetMapping
    @PreAuthorize(Access.STORE)
    public ProductListPage list(@PathVariable UUID storeId, @ModelAttribute ProductListRequest request,
            Authentication authentication) {
        boolean withPurchase = authentication.getAuthorities().stream()
                .anyMatch(authority -> Access.ARTICLE_STATS_CATEGORIES.contains(authority.getAuthority()));
        return service.list(storeId, request, withPurchase);
    }

    /** Historia cen jest częścią karty artykułu (też okno statystyk z raportów i wprowadzania danych). */
    @GetMapping("/{itm8}/prices")
    @PreAuthorize(Access.ARTICLE_STATS)
    public ProductPriceHistoryResponse prices(@PathVariable UUID storeId, @PathVariable String itm8) {
        return service.priceHistory(storeId, itm8);
    }

    /**
     * Zdjęcie produktu: własne, z portalu Grupy Muszkieterów (jak w eMEA) albo z zapasowego źródła, po EAN-ie z dokumentu i kodach artykułu. Zdjęcia są
     * publiczne, więc wystarczy dostęp do sklepu.
     */
    @GetMapping("/photo")
    @PreAuthorize(Access.STORE)
    public ProductPhotoResponse photo(@PathVariable UUID storeId, @RequestParam(required = false) String ean,
            @RequestParam(required = false) String itm8) {
        return photos.photo(storeId, ean, itm8);
    }

    /** Własne zdjęcie dodaje każdy, kto widzi kartę artykułu (także na sali telefonem); zmianę da się cofnąć. */
    @PutMapping("/{itm8}/photo")
    @PreAuthorize(Access.ARTICLE_STATS)
    public ProductPhotoChangeResponse uploadPhoto(@PathVariable UUID storeId, @PathVariable String itm8,
            @RequestParam("file") MultipartFile file, @AuthenticationPrincipal AppUserPrincipal principal) {
        return ownPhotos.upload(storeId, itm8, file, principal.getId());
    }

    @DeleteMapping("/photo/{id}")
    @PreAuthorize(Access.ARTICLE_STATS)
    public ProductPhotoChangeResponse removePhoto(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return ownPhotos.remove(storeId, id, principal.getId());
    }

    @PostMapping("/photo/{id}/restore")
    @PreAuthorize(Access.ARTICLE_STATS)
    public ProductPhotoChangeResponse restorePhoto(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return ownPhotos.restore(storeId, id, principal.getId());
    }
}
