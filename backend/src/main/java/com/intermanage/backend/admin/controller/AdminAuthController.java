package com.intermanage.backend.admin.controller;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.admin.dto.AdminCodeRequest;
import com.intermanage.backend.admin.dto.AdminEnrollmentResponse;
import com.intermanage.backend.admin.dto.AdminLoginResponse;
import com.intermanage.backend.admin.service.AdminAuthService;
import com.intermanage.backend.auth.dto.LoginRequest;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/** Logowanie do panelu administratora: hasło, potem kod z aplikacji (bez logowania, sprawdza je serwis). */
@RestController
@RequestMapping("/api/admin/auth")
public class AdminAuthController {

    private final AdminAuthService service;

    public AdminAuthController(AdminAuthService service) {
        this.service = service;
    }

    @PostMapping("/login")
    public AdminLoginResponse login(@Valid @RequestBody LoginRequest request, HttpServletResponse response) {
        return service.login(request.username(), request.password(), response);
    }

    @PostMapping("/enrollment")
    public AdminEnrollmentResponse enrollment(HttpServletRequest request) {
        return service.enrollment(request);
    }

    @PostMapping("/code")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void code(@Valid @RequestBody AdminCodeRequest body, HttpServletRequest request,
            HttpServletResponse response) {
        service.verifyCode(body.code(), request, response);
    }

    @PostMapping("/logout")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void logout(HttpServletResponse response) {
        service.logout(response);
    }
}
