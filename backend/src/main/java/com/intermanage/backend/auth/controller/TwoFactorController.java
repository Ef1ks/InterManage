package com.intermanage.backend.auth.controller;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.dto.CurrentPasswordRequest;
import com.intermanage.backend.auth.dto.TotpSetupResponse;
import com.intermanage.backend.auth.dto.TwoFactorCodeRequest;
import com.intermanage.backend.auth.dto.TwoFactorStatusResponse;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.auth.service.TwoFactorService;

import jakarta.validation.Valid;

/**
 * Weryfikacja dwuetapowa własnego konta (Moje konto): aplikacja uwierzytelniająca albo kod na e-mail. Włączenie,
 * zmiana i wyłączenie wymagają obecnego hasła, a metoda obowiązuje po pierwszym poprawnym kodzie.
 */
@RestController
@RequestMapping("/api/auth/two-factor")
public class TwoFactorController {

    private final TwoFactorService twoFactor;

    public TwoFactorController(TwoFactorService twoFactor) {
        this.twoFactor = twoFactor;
    }

    @GetMapping
    public TwoFactorStatusResponse status(@AuthenticationPrincipal AppUserPrincipal principal) {
        return twoFactor.status(principal.getId());
    }

    /** Kod QR do aplikacji; obowiązuje dopiero po {@code /totp/confirm}. */
    @PostMapping("/totp")
    public TotpSetupResponse startTotp(@AuthenticationPrincipal AppUserPrincipal principal,
            @Valid @RequestBody CurrentPasswordRequest request) {
        return twoFactor.startTotp(principal.getId(), request.currentPassword());
    }

    @PostMapping("/totp/confirm")
    public TwoFactorStatusResponse confirmTotp(@AuthenticationPrincipal AppUserPrincipal principal,
            @Valid @RequestBody TwoFactorCodeRequest request) {
        return twoFactor.confirmTotp(principal.getId(), request.code());
    }

    /** Kod na adres konta; kody na e-mail obowiązują dopiero po {@code /email/confirm}. */
    @PostMapping("/email")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void startEmail(@AuthenticationPrincipal AppUserPrincipal principal,
            @Valid @RequestBody CurrentPasswordRequest request) {
        twoFactor.startEmail(principal.getId(), request.currentPassword());
    }

    @PostMapping("/email/confirm")
    public TwoFactorStatusResponse confirmEmail(@AuthenticationPrincipal AppUserPrincipal principal,
            @Valid @RequestBody TwoFactorCodeRequest request) {
        return twoFactor.confirmEmail(principal.getId(), request.code());
    }

    @PostMapping("/disable")
    public TwoFactorStatusResponse disable(@AuthenticationPrincipal AppUserPrincipal principal,
            @Valid @RequestBody CurrentPasswordRequest request) {
        return twoFactor.disable(principal.getId(), request.currentPassword());
    }
}
