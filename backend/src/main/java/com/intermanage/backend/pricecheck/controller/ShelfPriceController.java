package com.intermanage.backend.pricecheck.controller;

import java.math.BigDecimal;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.pricecheck.dto.ShelfPriceReport;
import com.intermanage.backend.pricecheck.service.ShelfPriceService;

/** Ceny na półce: gazetka, cadencier i marża wymagana wobec dzisiejszej ceny na kasie. */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/shelf-prices")
public class ShelfPriceController {

    private final ShelfPriceService service;

    public ShelfPriceController(ShelfPriceService service) {
        this.service = service;
    }

    /** {@code minGap}: dopuszczalne odchylenie marży od wymaganej w punktach procentowych (domyślnie 0). */
    @GetMapping
    @PreAuthorize("hasAuthority('REPORT_SHELF_PRICES:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public ShelfPriceReport report(@PathVariable UUID storeId, @RequestParam(required = false) BigDecimal minGap) {
        return service.report(storeId, minGap);
    }
}
