package com.intermanage.backend.offer.controller;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.offer.dto.InboxFetchResponse;
import com.intermanage.backend.offer.dto.OfferCartLine;
import com.intermanage.backend.offer.dto.OfferCartRequest;
import com.intermanage.backend.offer.dto.OfferItemFilter;
import com.intermanage.backend.offer.dto.OfferItemPage;
import com.intermanage.backend.offer.dto.OfferOrderResponse;
import com.intermanage.backend.offer.dto.OfferOrderSummary;
import com.intermanage.backend.offer.dto.OfferSenderRequest;
import com.intermanage.backend.offer.dto.OfferSenderResponse;
import com.intermanage.backend.offer.dto.OfferSettings;
import com.intermanage.backend.offer.dto.SupplierOfferListResponse;
import com.intermanage.backend.offer.service.OfferBoardService;
import com.intermanage.backend.offer.service.OfferOrderService;
import com.intermanage.backend.offer.service.OfferSenderService;
import com.intermanage.backend.offer.service.OfferSettingsService;
import com.intermanage.backend.offer.service.SupplierOfferService;
import com.intermanage.backend.sales.service.PeriodSummaryService.ExportFile;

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
    private final OfferBoardService board;
    private final OfferOrderService orders;
    private final OfferSettingsService settings;

    public SupplierOfferController(SupplierOfferService service, OfferSenderService senders,
            OfferBoardService board, OfferOrderService orders, OfferSettingsService settings) {
        this.service = service;
        this.senders = senders;
        this.board = board;
        this.orders = orders;
        this.settings = settings;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public SupplierOfferListResponse list(@PathVariable UUID storeId) {
        return service.list(storeId);
    }

    @GetMapping("/items")
    @PreAuthorize(VIEW)
    public OfferItemPage items(@PathVariable UUID storeId, @Valid @ModelAttribute OfferItemFilter filter,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return board.items(storeId, principal.getId(), filter);
    }

    @PutMapping("/settings")
    @PreAuthorize(EDIT)
    public OfferSettings saveSettings(@PathVariable UUID storeId, @Valid @RequestBody OfferSettings request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return settings.save(storeId, principal.getId(), request);
    }

    /** POST, bo koszyk bywa długi; niczego nie zmienia. */
    @PostMapping("/cart")
    @PreAuthorize(VIEW)
    public List<OfferCartLine> cart(@PathVariable UUID storeId, @Valid @RequestBody OfferCartRequest request) {
        return orders.cart(request);
    }

    @PostMapping("/cart/xlsx")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> cartXlsx(@PathVariable UUID storeId, @Valid @RequestBody OfferCartRequest request) {
        return file(orders.cartXlsx(request));
    }

    @GetMapping("/orders")
    @PreAuthorize(VIEW)
    public List<OfferOrderSummary> orders(@PathVariable UUID storeId) {
        return orders.history(storeId);
    }

    /** Zamawianie to codzienna praca narzędziem, więc wystarczy VIEW (jak wysyłka zamówienia garmażu). */
    @PostMapping("/orders")
    @PreAuthorize(VIEW)
    @ResponseStatus(HttpStatus.CREATED)
    public List<OfferOrderSummary> confirm(@PathVariable UUID storeId, @Valid @RequestBody OfferCartRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return orders.confirm(storeId, principal.getId(), request);
    }

    @GetMapping("/orders/{orderId}")
    @PreAuthorize(VIEW)
    public OfferOrderResponse order(@PathVariable UUID storeId, @PathVariable UUID orderId) {
        return orders.order(storeId, orderId);
    }

    @GetMapping("/orders/{orderId}/xlsx")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> orderXlsx(@PathVariable UUID storeId, @PathVariable UUID orderId) {
        return file(orders.orderXlsx(storeId, orderId));
    }

    @DeleteMapping("/orders/{orderId}")
    @PreAuthorize(VIEW)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void deleteOrder(@PathVariable UUID storeId, @PathVariable UUID orderId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        orders.delete(storeId, orderId, principal.getId());
    }

    @PostMapping("/orders/{orderId}/restore")
    @PreAuthorize(VIEW)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void restoreOrder(@PathVariable UUID storeId, @PathVariable UUID orderId) {
        orders.restore(storeId, orderId);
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

    private static ResponseEntity<byte[]> file(ExportFile file) {
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }
}
