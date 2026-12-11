package com.intermanage.backend.auth.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.dto.CreateUserRequest;
import com.intermanage.backend.auth.dto.UpdateUserRequest;
import com.intermanage.backend.auth.dto.UserResponse;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.auth.service.TwoFactorService;
import com.intermanage.backend.auth.service.UserService;

import jakarta.validation.Valid;

/** Tylko dla właściciela - reguła dla /api/settings/** w SecurityConfig. */
@RestController
@RequestMapping("/api/settings/users")
public class UserController {

    private final UserService userService;
    private final TwoFactorService twoFactor;

    public UserController(UserService userService, TwoFactorService twoFactor) {
        this.userService = userService;
        this.twoFactor = twoFactor;
    }

    /** Zgubiony telefon albo adres: wyłącza weryfikację dwuetapową konta (pracownik włączy ją znowu w Moim koncie). */
    @PostMapping("/{id}/two-factor/disable")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void disableTwoFactor(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        twoFactor.disableByAdmin(id, principal.getId());
    }

    @GetMapping
    public List<UserResponse> list() {
        return userService.list();
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public UserResponse create(@Valid @RequestBody CreateUserRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return userService.create(request, principal.getId());
    }

    @PostMapping("/{id}/activation-link")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resendActivationLink(@PathVariable UUID id) {
        userService.resendActivationLink(id);
    }

    @PutMapping("/{id}")
    public UserResponse update(@PathVariable UUID id, @Valid @RequestBody UpdateUserRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return userService.update(id, request, principal.getId());
    }

    /** Usunięcie konta (znacznik); toast „Przywróć” woła {@code restore}. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        userService.delete(id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    public UserResponse restore(@PathVariable UUID id) {
        return userService.restore(id);
    }
}
