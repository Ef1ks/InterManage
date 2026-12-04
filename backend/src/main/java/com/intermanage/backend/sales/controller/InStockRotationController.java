package com.intermanage.backend.sales.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.sales.dto.InStockRotationRequest;
import com.intermanage.backend.sales.dto.InStockRotationResponse;
import com.intermanage.backend.sales.service.InStockRotationService;

import jakarta.validation.Valid;

/**
 * Stan i rotacja na stanie do okna zamówienia. Okno otwierają różne narzędzia (zerówki, braki, kolektory), więc
 * wystarczy dostęp do sklepu, jak przy wyszukiwarce kartoteki, która też pokazuje stan i rotację.
 */
@RestController
public class InStockRotationController {

    private final InStockRotationService service;

    public InStockRotationController(InStockRotationService service) {
        this.service = service;
    }

    /** POST, bo lista ITM8 bywa za długa na adres; nic nie zmienia. */
    @PostMapping("/api/stores/{storeId}/reports/in-stock-rotation")
    @PreAuthorize(Access.STORE)
    public List<InStockRotationResponse> rotation(@PathVariable UUID storeId,
            @Valid @RequestBody InStockRotationRequest request) {
        return service.rotation(storeId, request.itm8s());
    }
}
