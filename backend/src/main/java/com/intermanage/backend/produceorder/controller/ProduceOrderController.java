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
import com.intermanage.backend.portal.service.PortalService;
import com.intermanage.backend.produceorder.dto.ProduceCalendar;
import com.intermanage.backend.produceorder.dto.ProduceDeliveryDays;
import com.intermanage.backend.produceorder.dto.ProduceKindRequest;
import com.intermanage.backend.produceorder.dto.ProduceLeaflets;
import com.intermanage.backend.produceorder.dto.ProduceNameMoveRequest;
import com.intermanage.backend.produceorder.dto.ProduceOrderProposal;
import com.intermanage.backend.produceorder.dto.ProduceOrderSettingsRequest;
import com.intermanage.backend.produceorder.dto.ProduceRecountList;
import com.intermanage.backend.produceorder.dto.ProduceRecountRequest;
import com.intermanage.backend.produceorder.service.ProduceCalendarService;
import com.intermanage.backend.produceorder.service.ProduceDeliveryDayService;
import com.intermanage.backend.produceorder.service.ProduceLeafletService;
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
    private final ProduceLeafletService leaflets;
    private final ProduceDeliveryDayService deliveryDays;
    private final PortalService portal;

    public ProduceOrderController(ProduceOrderService orders, ProduceCalendarService calendar,
            ProduceRecountService recounts, ProduceLeafletService leaflets, ProduceDeliveryDayService deliveryDays,
            PortalService portal) {
        this.orders = orders;
        this.calendar = calendar;
        this.recounts = recounts;
        this.leaflets = leaflets;
        this.deliveryDays = deliveryDays;
        this.portal = portal;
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

    /** Formularze IMC (gazetki i stała oferta), wspólne dla sklepów. */
    @GetMapping("/leaflets")
    @PreAuthorize(VIEW)
    public ProduceLeaflets leaflets(@PathVariable UUID storeId) {
        return leaflets.list(portal.produceCheck());
    }

    /** Ile zamówić w tym sklepie na każdą dostawę z formularzy. */
    @GetMapping("/leaflets/quantities")
    @PreAuthorize(VIEW)
    public ProduceLeaflets.Quantities leafletQuantities(@PathVariable UUID storeId) {
        return orders.leafletQuantities(storeId);
    }

    /** Pobranie nowych formularzy przez agenta: niczego nie zmienia, więc VIEW. */
    @PostMapping("/leaflets/refresh")
    @PreAuthorize(VIEW)
    public void refreshLeaflets(@PathVariable UUID storeId) {
        portal.refreshProduce(storeId);
    }

    @GetMapping("/delivery-days")
    @PreAuthorize(VIEW)
    public ProduceDeliveryDays deliveryDays(@PathVariable UUID storeId) {
        return deliveryDays.list(storeId);
    }

    @PostMapping("/delivery-days")
    @PreAuthorize(EDIT)
    public ProduceDeliveryDays.Day addDeliveryDay(@PathVariable UUID storeId,
            @Valid @RequestBody ProduceDeliveryDays.Add request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return deliveryDays.add(storeId, request.day(), principal.getId());
    }

    @DeleteMapping("/delivery-days/{id}")
    @PreAuthorize(EDIT)
    public void deleteDeliveryDay(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        deliveryDays.delete(storeId, id, principal.getId());
    }

    @PostMapping("/delivery-days/{id}/restore")
    @PreAuthorize(EDIT)
    public void restoreDeliveryDay(@PathVariable UUID storeId, @PathVariable UUID id) {
        deliveryDays.restore(storeId, id);
    }

    @PutMapping("/leaflets/lines/{lineId}/kind")
    @PreAuthorize(EDIT)
    public void changeLeafletKind(@PathVariable UUID storeId, @PathVariable UUID lineId,
            @RequestBody ProduceLeaflets.KindChange request, @AuthenticationPrincipal AppUserPrincipal principal) {
        leaflets.changeKind(lineId, request.kindId(), principal.getId());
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
