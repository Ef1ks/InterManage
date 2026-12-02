package com.intermanage.backend.auth.controller;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.dto.UserLayoutRequest;
import com.intermanage.backend.auth.dto.UserLayoutResponse;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.auth.service.UserLayoutService;

import jakarta.validation.Valid;

/** Układy ekranów zalogowanego konta (każdy zalogowany, tylko własne), np. pasek i kolumny Wprowadzania danych. */
@RestController
@RequestMapping("/api/auth/layouts")
public class UserLayoutController {

    private final UserLayoutService service;

    public UserLayoutController(UserLayoutService service) {
        this.service = service;
    }

    @GetMapping("/{key}")
    public UserLayoutResponse get(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable String key) {
        return service.get(principal.getId(), key);
    }

    @PutMapping("/{key}")
    public UserLayoutResponse save(@AuthenticationPrincipal AppUserPrincipal principal, @PathVariable String key,
            @Valid @RequestBody UserLayoutRequest request) {
        return service.save(principal.getId(), key, request.data());
    }
}
