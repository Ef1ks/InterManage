package com.intermanage.backend.auth.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import jakarta.validation.Valid;

import com.intermanage.backend.auth.dto.PermissionModuleReviewRequest;
import com.intermanage.backend.auth.dto.PermissionModulesResponse;
import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.auth.service.PermissionModuleService;

/** Nowe moduły czekające na uprawnienia. Tylko właściciel, jak całe {@code /api/settings/**}. */
@RestController
@RequestMapping("/api/settings/permission-modules")
public class PermissionModuleSettingsController {

    private final PermissionModuleService modules;

    public PermissionModuleSettingsController(PermissionModuleService modules) {
        this.modules = modules;
    }

    @GetMapping
    public PermissionModulesResponse pending() {
        return modules.pending();
    }

    /** Decyzja dla wszystkich sklepów: poziomy rang albo (puste) tylko Aderon. Zwraca, co jeszcze czeka. */
    @PostMapping("/{module}/review")
    public PermissionModulesResponse review(@PathVariable PermissionCategory module,
            @Valid @RequestBody PermissionModuleReviewRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return modules.review(module, request.levels(), principal.getId());
    }
}
