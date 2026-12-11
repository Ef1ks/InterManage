package com.intermanage.backend.auth.controller;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.dto.ActivateRequest;
import com.intermanage.backend.auth.dto.ChangePasswordRequest;
import com.intermanage.backend.auth.dto.DownloadNotificationsRequest;
import com.intermanage.backend.auth.dto.LoginRequest;
import com.intermanage.backend.auth.dto.MeResponse;
import com.intermanage.backend.auth.dto.MobileLoginRequest;
import com.intermanage.backend.auth.dto.MobileLoginResponse;
import com.intermanage.backend.auth.dto.PasswordResetCheckResponse;
import com.intermanage.backend.auth.dto.PasswordResetConfirmRequest;
import com.intermanage.backend.auth.dto.PasswordResetRequest;
import com.intermanage.backend.auth.dto.SetUpPasswordRequest;
import com.intermanage.backend.auth.dto.TwoFactorChallengeResponse;
import com.intermanage.backend.auth.dto.TwoFactorLoginRequest;
import com.intermanage.backend.auth.dto.TwoFactorResendRequest;
import com.intermanage.backend.auth.entity.TwoFactorPurpose;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.auth.security.AutoLogout;
import com.intermanage.backend.auth.security.BackgroundAccounts;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.auth.security.PasswordLogin;
import com.intermanage.backend.auth.service.AccountSwitchService;
import com.intermanage.backend.auth.service.AuthService;
import com.intermanage.backend.auth.service.PasswordResetService;
import com.intermanage.backend.auth.service.TwoFactorService;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

/**
 * Logowanie ustawia ciasteczko HttpOnly z JWT. Wylogowanie ({@code POST /api/auth/logout}, czyści ciasteczko)
 * obsługuje Spring Security, patrz {@link com.intermanage.backend.auth.config.SecurityConfig}.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

    private final AuthService authService;
    private final PasswordLogin passwordLogin;
    private final JwtService jwtService;
    private final AccountSwitchService accountSwitch;
    private final BackgroundAccounts backgroundAccounts;
    private final AutoLogout autoLogout;
    private final TwoFactorService twoFactor;
    private final PasswordResetService passwordReset;

    public AuthController(AuthService authService, PasswordLogin passwordLogin, JwtService jwtService,
            AccountSwitchService accountSwitch, BackgroundAccounts backgroundAccounts, AutoLogout autoLogout,
            TwoFactorService twoFactor, PasswordResetService passwordReset) {
        this.twoFactor = twoFactor;
        this.passwordReset = passwordReset;
        this.authService = authService;
        this.passwordLogin = passwordLogin;
        this.jwtService = jwtService;
        this.accountSwitch = accountSwitch;
        this.backgroundAccounts = backgroundAccounts;
        this.autoLogout = autoLogout;
    }

    /** Ustawia ciasteczko XSRF-TOKEN; frontend woła to przed pierwszym żądaniem modyfikującym. */
    @GetMapping("/csrf")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void csrf(CsrfToken token) {
        token.getToken();
    }

    /**
     * Login i hasło. Konto z weryfikacją dwuetapową dostaje {@code 202} z krokiem kodu
     * ({@link TwoFactorChallengeResponse}, bez ciasteczka), a loguje dopiero {@code POST /login/two-factor}.
     */
    @PostMapping("/login")
    public ResponseEntity<Object> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest,
            HttpServletResponse response) {
        AppUserPrincipal principal = passwordLogin.authenticate(request.username(), request.password());
        boolean rememberMe = Boolean.TRUE.equals(request.rememberMe());
        return twoFactor.challengeFor(principal, TwoFactorPurpose.LOGIN, rememberMe)
                .<ResponseEntity<Object>>map(challenge -> ResponseEntity.accepted().body(challenge))
                .orElseGet(() -> ResponseEntity.ok(signIn(principal, rememberMe, httpRequest, response)));
    }

    /** Drugi krok logowania w przeglądarce: kod z aplikacji albo z maila. */
    @PostMapping("/login/two-factor")
    public MeResponse loginTwoFactor(@Valid @RequestBody TwoFactorLoginRequest request,
            HttpServletRequest httpRequest, HttpServletResponse response) {
        TwoFactorService.Completed completed = twoFactor.verify(request.challenge(), request.code(),
                TwoFactorPurpose.LOGIN);
        return signIn(completed.principal(), completed.rememberMe(), httpRequest, response);
    }

    /** „Wyślij kod ponownie” przy kodach na e-mail (logowanie i dodanie konta). */
    @PostMapping("/login/two-factor/resend")
    public TwoFactorChallengeResponse resendTwoFactor(@Valid @RequestBody TwoFactorResendRequest request) {
        return twoFactor.resend(request.challenge());
    }

    private MeResponse signIn(AppUserPrincipal principal, boolean rememberMe, HttpServletRequest httpRequest,
            HttpServletResponse response) {
        jwtService.writeTokenCookie(response, principal, rememberMe);
        // Konto zalogowane w tle przestaje nim być, gdy loguje się na nie hasłem.
        accountSwitch.dropFromBackground(httpRequest, response, principal.getId());
        return authService.me(principal.getId());
    }

    /**
     * Logowanie z aplikacji mobilnej: token wraca w treści (z „nie wylogowuj mnie”), a aplikacja wysyła go w
     * {@code Authorization: Bearer}. Bez ciasteczka i bez CSRF. Konto z weryfikacją dwuetapową dostaje {@code 202}
     * z krokiem kodu, a token dopiero z {@code POST /mobile/login/two-factor}.
     */
    @PostMapping("/mobile/login")
    public ResponseEntity<Object> mobileLogin(@Valid @RequestBody MobileLoginRequest request) {
        AppUserPrincipal principal = passwordLogin.authenticate(request.username(), request.password());
        return twoFactor.challengeFor(principal, TwoFactorPurpose.MOBILE, true)
                .<ResponseEntity<Object>>map(challenge -> ResponseEntity.accepted().body(challenge))
                .orElseGet(() -> ResponseEntity.ok(mobileSignIn(principal)));
    }

    @PostMapping("/mobile/login/two-factor")
    public MobileLoginResponse mobileLoginTwoFactor(@Valid @RequestBody TwoFactorLoginRequest request) {
        return mobileSignIn(twoFactor.verify(request.challenge(), request.code(), TwoFactorPurpose.MOBILE).principal());
    }

    @PostMapping("/mobile/login/two-factor/resend")
    public TwoFactorChallengeResponse mobileResendTwoFactor(@Valid @RequestBody TwoFactorResendRequest request) {
        return twoFactor.resend(request.challenge());
    }

    private MobileLoginResponse mobileSignIn(AppUserPrincipal principal) {
        return new MobileLoginResponse(jwtService.issueToken(principal, true), authService.me(principal.getId()));
    }

    /** „Nie pamiętasz hasła?”: zawsze 204, link idzie tylko na adres istniejącego konta. */
    @PostMapping("/password/reset-request")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void requestPasswordReset(@Valid @RequestBody PasswordResetRequest request) {
        passwordReset.request(request.login());
    }

    /** Czy link z maila jeszcze działa (400, gdy nie). */
    @GetMapping("/password/reset")
    public PasswordResetCheckResponse checkPasswordReset(@RequestParam String token) {
        return passwordReset.check(token);
    }

    /** Nowe hasło z linku: wylogowuje konto wszędzie, potem zwykłe logowanie (z kodem, jeśli konto go ma). */
    @PostMapping("/password/reset")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void resetPassword(@Valid @RequestBody PasswordResetConfirmRequest request) {
        passwordReset.reset(request.token(), request.newPassword());
    }

    /** Link z maila: zużywa token i loguje pracownika, który musi od razu ustawić hasło. */
    @PostMapping("/activate")
    public MeResponse activate(@Valid @RequestBody ActivateRequest request, HttpServletResponse response) {
        AppUserPrincipal principal = authService.activate(request.token());
        jwtService.writeTokenCookie(response, principal, false);
        return authService.me(principal.getId());
    }

    @PostMapping("/password/setup")
    public MeResponse setUpPassword(@AuthenticationPrincipal AppUserPrincipal principal,
            @Valid @RequestBody SetUpPasswordRequest request, HttpServletRequest httpRequest,
            HttpServletResponse response) {
        AppUserPrincipal updated = authService.setUpPassword(principal.getId(), request.newPassword());
        jwtService.writeTokenCookie(response, updated, jwtService.rememberMe(httpRequest));
        return authService.me(updated.getId());
    }

    /**
     * Blokada po bezczynności z przeglądarki: konto chronione PIN-em (albo hasłem) idzie do tła, a strona pokazuje
     * logowanie z listą kont. Konto bez wymogu PIN-u zostaje bez zmian (przejście na nie i tak nie pyta o PIN).
     */
    @PostMapping("/lock")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void lock(@AuthenticationPrincipal AppUserPrincipal principal, HttpServletRequest httpRequest,
            HttpServletResponse response) {
        if (JwtService.bearerToken(httpRequest) != null || !autoLogout.rules(principal.getId()).pinProtected()) {
            return;
        }
        backgroundAccounts.moveToBackground(httpRequest, response, principal, jwtService.rememberMe(httpRequest));
    }

    @GetMapping("/me")
    public MeResponse me(@AuthenticationPrincipal AppUserPrincipal principal) {
        return authService.me(principal.getId());
    }

    @PutMapping("/password")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void changePassword(@AuthenticationPrincipal AppUserPrincipal principal,
            @Valid @RequestBody ChangePasswordRequest request, HttpServletRequest httpRequest,
            HttpServletResponse response) {
        AppUserPrincipal updated = authService.changeOwnPassword(
                principal.getId(), request.currentPassword(), request.newPassword());

        // Tokeny z innych urządzeń wygasną (nowa wersja sesji), bieżące dostaje nowy token.
        jwtService.writeTokenCookie(response, updated, jwtService.rememberMe(httpRequest));
    }

    /** Pasek i licznik nowych wersji programów z „Do pobrania” (Moje konto). */
    @PutMapping("/download-notifications")
    public MeResponse setDownloadNotifications(@AuthenticationPrincipal AppUserPrincipal principal,
            @Valid @RequestBody DownloadNotificationsRequest request) {
        return authService.setDownloadNotifications(principal.getId(), request.enabled());
    }
}
