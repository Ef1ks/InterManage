package com.intermanage.backend.admin.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.admin.dto.AdminSessionResponse;
import com.intermanage.backend.auth.security.AppUserPrincipal;

/** Sesja panelu administratora (tylko z {@code AdminSession.AUTHORITY}, reguła w SecurityConfig). */
@RestController
@RequestMapping("/api/admin/session")
public class AdminSessionController {

    @GetMapping
    public AdminSessionResponse session(@AuthenticationPrincipal AppUserPrincipal principal) {
        return new AdminSessionResponse(principal.getId(), principal.getUsername());
    }
}
