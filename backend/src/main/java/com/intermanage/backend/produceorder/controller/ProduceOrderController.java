package com.intermanage.backend.produceorder.controller;

import java.time.LocalDate;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.produceorder.dto.ProduceCalendar;
import com.intermanage.backend.produceorder.dto.ProduceKindRequest;
import com.intermanage.backend.produceorder.dto.ProduceNameMoveRequest;
import com.intermanage.backend.produceorder.dto.ProduceOrderProposal;
import com.intermanage.backend.produceorder.dto.ProduceOrderSettingsRequest;
import com.intermanage.backend.produceorder.dto.ProduceRecountList;
import com.intermanage.backend.produceorder.dto.ProduceRecountRequest;
import com.intermanage.backend.produceorder.service.ProduceCalendarService;
import com.intermanage.backend.produceorder.service.ProduceOrderService;
import com.intermanage.backend.produceorder.service.ProduceRecountService;

import jakarta.validation.Valid;

/**
 * Zamówienie warzyw i owoców: propozycja ilości, wspólny dla sklepów kalendarz sezonowości i lista artykułów do
 * przeliczenia.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/produce-orders")
public class ProduceOrderController {

    private static final String VIEW =
            "hasAuthority('ORDERS:VIEW') and @storeAccess.canAccess(authentication, #storeId)";
    private static final String EDIT =
            "hasAuthority('ORDERS:EDIT') and @storeAccess.canAccess(authentication, #storeId)";

    private final ProduceOrderService orders;
    private final ProduceCalendarService calendar;
    private final ProduceRecountService recounts;

    public ProduceOrderController(ProduceOrderService orders, ProduceCalendarService calendar,
            ProduceRecountService recounts) {
        this.orders = orders;
        this.calendar = calendar;
        this.recounts = recounts;
    }

    @GetMapping("/proposal")
    @PreAuthorize(VIEW)
    public ProduceOrderProposal proposal(@PathVariable UUID storeId, @RequestParam LocalDate orderDate,
            @RequestParam LocalDate deliveryDate, @RequestParam LocalDate nextDeliveryDate) {
        return orders.proposal(storeId, orderDate, deliveryDate, nextDeliveryDate);
    }

    @PutMapping("/settings")
    @PreAuthorize(EDIT)
    public void changeSettings(@PathVariable UUID storeId, @Valid @RequestBody ProduceOrderSettingsRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        orders.changeSettings(storeId, request.useStock(), principal.getId());
    }

    @GetMapping("/recount")
    @PreAuthorize(VIEW)
    public ProduceRecountList recount(@PathVariable UUID storeId) {
        return recounts.list(storeId);
    }

    /** Przeliczenie to praca pracownika na stoisku, więc VIEW, jak inwentaryzacja z kolektora. */
    @PostMapping("/recount")
    @PreAuthorize(VIEW)
    public ProduceRecountList.Counted count(@PathVariable UUID storeId,
            @Valid @RequestBody ProduceRecountRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return recounts.count(storeId, request, principal.getId());
    }

    @GetMapping("/calendar")
    @PreAuthorize(VIEW)
    public ProduceCalendar calendar(@PathVariable UUID storeId) {
        return calendar.calendar();
    }

    @PostMapping("/calendar/build")
    @PreAuthorize(EDIT)
    public ProduceCalendar.Run build(@PathVariable UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return calendar.build(storeId, principal.getId());
    }

    @PutMapping("/calendar/kinds/{kindId}")
    @PreAuthorize(EDIT)
    public void update(@PathVariable UUID storeId, @PathVariable UUID kindId,
            @Valid @RequestBody ProduceKindRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        calendar.update(kindId, request, principal.getId());
    }

    @DeleteMapping("/calendar/kinds/{kindId}")
    @PreAuthorize(EDIT)
    public void delete(@PathVariable UUID storeId, @PathVariable UUID kindId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        calendar.delete(kindId, principal.getId());
    }

    @PostMapping("/calendar/kinds/{kindId}/restore")
    @PreAuthorize(EDIT)
    public void restore(@PathVariable UUID storeId, @PathVariable UUID kindId) {
        calendar.restore(kindId);
    }

    @PutMapping("/calendar/names")
    @PreAuthorize(EDIT)
    public void move(@PathVariable UUID storeId, @Valid @RequestBody ProduceNameMoveRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        calendar.move(request, principal.getId());
    }
}
