package com.intermanage.backend.admin.controller;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.admin.dto.AdminAlertResponse;
import com.intermanage.backend.admin.dto.AdminLogPage;
import com.intermanage.backend.admin.dto.AlertRuleResponse;
import com.intermanage.backend.admin.dto.AlertSummaryResponse;
import com.intermanage.backend.admin.service.AdminAlertService;
import com.intermanage.backend.auth.security.AppUserPrincipal;

/** Alerty z wykrywania nieprawidłowości. Tylko z sesją panelu (reguła {@code /api/admin/**} w SecurityConfig). */
@RestController
@RequestMapping("/api/admin/alerts")
public class AdminAlertController {

    private final AdminAlertService alerts;

    public AdminAlertController(AdminAlertService alerts) {
        this.alerts = alerts;
    }

    @GetMapping("/summary")
    public AlertSummaryResponse summary() {
        return alerts.summary();
    }

    @GetMapping("/open")
    public List<AdminAlertResponse> open() {
        return alerts.open();
    }

    @GetMapping("/resolved")
    public AdminLogPage<AdminAlertResponse> resolved(@RequestParam(required = false) Instant beforeAt,
            @RequestParam(required = false) UUID beforeId) {
        return alerts.resolved(beforeAt, beforeId);
    }

    @GetMapping("/rules")
    public List<AlertRuleResponse> rules() {
        return alerts.rules();
    }

    /** Sprawdza reguły od razu, bez czekania na następną minutę. */
    @PostMapping("/check")
    public AlertSummaryResponse check() {
        return alerts.check();
    }

    @PostMapping("/{id}/resolve")
    public AdminAlertResponse resolve(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        return alerts.resolve(id, principal.getId());
    }

    @PostMapping("/resolve-all")
    public Map<String, Integer> resolveAll(@AuthenticationPrincipal AppUserPrincipal principal) {
        return Map.of("resolved", alerts.resolveAll(principal.getId()));
    }

    @PostMapping("/{id}/reopen")
    public AdminAlertResponse reopen(@PathVariable UUID id) {
        return alerts.reopen(id);
    }
}
