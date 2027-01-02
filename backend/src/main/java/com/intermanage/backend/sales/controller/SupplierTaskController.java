package com.intermanage.backend.sales.controller;

import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.sales.dto.SupplierTaskAnswersRequest;
import com.intermanage.backend.sales.dto.SupplierTaskFilesRequest;
import com.intermanage.backend.sales.dto.SupplierTaskFilesResult;
import com.intermanage.backend.sales.service.SupplierTaskFileService;
import com.intermanage.backend.sales.service.SupplierTaskService;

import jakarta.validation.Valid;

/**
 * Pliki zakupów dostawców z listy zadań. Przygotowanie niczego nie zapisuje; odpowiedzi zapamiętuje {@code REPORT_SUPPLIER_TURNOVER:EDIT},
 * bo są wspólne dla sklepów.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/supplier-tasks")
public class SupplierTaskController {

    private final SupplierTaskFileService files;
    private final SupplierTaskService tasks;

    public SupplierTaskController(SupplierTaskFileService files, SupplierTaskService tasks) {
        this.files = files;
        this.tasks = tasks;
    }

    @PostMapping("/files")
    @PreAuthorize("hasAuthority('REPORT_SUPPLIER_TURNOVER:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public SupplierTaskFilesResult files(@PathVariable UUID storeId,
            @Valid @RequestBody SupplierTaskFilesRequest request) {
        return files.files(storeId, request.year(), request.month(), request.answers());
    }

    @PostMapping("/answers")
    @PreAuthorize("hasAuthority('REPORT_SUPPLIER_TURNOVER:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public void saveAnswers(@PathVariable UUID storeId, @Valid @RequestBody SupplierTaskAnswersRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        tasks.saveAnswers(request.answers(), principal.getId());
    }
}
