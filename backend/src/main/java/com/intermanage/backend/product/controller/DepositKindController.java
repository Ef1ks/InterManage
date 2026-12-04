package com.intermanage.backend.product.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.product.dto.DepositKindResponse;
import com.intermanage.backend.product.service.DepositKindService;

/** Słownik kodów kaucji sklepu z listy opakowań zwrotnych: dla każdego z dostępem do sklepu. */
@RestController
public class DepositKindController {

    private final DepositKindService depositKindService;

    public DepositKindController(DepositKindService depositKindService) {
        this.depositKindService = depositKindService;
    }

    @GetMapping("/api/stores/{storeId}/deposit-kinds")
    @PreAuthorize(Access.STORE)
    public List<DepositKindResponse> kinds(@PathVariable UUID storeId) {
        return depositKindService.kinds(storeId);
    }
}
