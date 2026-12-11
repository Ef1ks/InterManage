package com.intermanage.backend.admin.service;

import java.time.Duration;
import java.time.Instant;
import java.util.OptionalLong;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.admin.component.LoginLog;
import com.intermanage.backend.common.component.QrSvg;
import com.intermanage.backend.common.component.Totp;
import com.intermanage.backend.admin.dto.AdminEnrollmentResponse;
import com.intermanage.backend.admin.dto.AdminLoginResponse;
import com.intermanage.backend.admin.entity.AdminTotp;
import com.intermanage.backend.admin.entity.LoginResult;
import com.intermanage.backend.admin.repository.AdminTotpRepository;
import com.intermanage.backend.auth.security.AdminSession;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.auth.security.BackgroundAccounts;
import com.intermanage.backend.auth.security.PasswordLogin;
import com.intermanage.backend.auth.security.RateLimitFilter;
import com.intermanage.backend.auth.security.RequestLimits;
import com.intermanage.backend.common.component.SecretCipher;
import com.intermanage.backend.common.exception.ApiException;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

/**
 * Logowanie do panelu administratora w dwóch krokach: hasło właściciela, potem kod z aplikacji uwierzytelniającej
 * (TOTP). Przy pierwszym logowaniu zamiast kodu łączy się aplikację: kod QR, a pierwszy poprawny kod ją potwierdza.
 * Zgubiony telefon: {@code update admin_totp set revoked_at = now() where user_id = …} i ponowne połączenie.
 */
@Service
public class AdminAuthService {

    static final String ISSUER = "Intermanage Admin";
    private static final Logger log = LoggerFactory.getLogger(AdminAuthService.class);

    private final PasswordLogin passwordLogin;
    private final AdminSession session;
    private final BackgroundAccounts accounts;
    private final AdminTotpRepository totps;
    private final SecretCipher cipher;
    private final RequestLimits limits;
    private final LoginLog loginLog;

    public AdminAuthService(PasswordLogin passwordLogin, AdminSession session, BackgroundAccounts accounts,
            AdminTotpRepository totps, SecretCipher cipher, RequestLimits limits, LoginLog loginLog) {
        this.passwordLogin = passwordLogin;
        this.session = session;
        this.accounts = accounts;
        this.totps = totps;
        this.cipher = cipher;
        this.limits = limits;
        this.loginLog = loginLog;
    }

    @Transactional(readOnly = true)
    public AdminLoginResponse login(String username, String password, HttpServletResponse response) {
        AppUserPrincipal principal = passwordLogin.authenticate(username, password);
        if (!principal.isOwner()) {
            log.warn("Próba wejścia do panelu administratora z konta bez roli właściciela: {}", principal.getUsername());
            loginLog.record(principal.getUsername(), principal.getId(), LoginResult.NOT_OWNER);
            throw ApiException.forbidden("Panel administratora jest tylko dla właściciela aplikacji.");
        }
        if (principal.has(AppUserPrincipal.PASSWORD_SETUP_AUTHORITY)) {
            throw ApiException.forbidden("Najpierw ustaw własne hasło w aplikacji sklepu, potem wejdź do panelu.");
        }
        session.startPending(response, principal);
        boolean confirmed = totps.findByUserIdAndRevokedAtIsNull(principal.getId()).filter(AdminTotp::isConfirmed)
                .isPresent();
        return new AdminLoginResponse(confirmed ? AdminLoginResponse.Step.CODE : AdminLoginResponse.Step.ENROLL);
    }

    /** Kod QR do połączenia aplikacji; ten sam do potwierdzenia, więc odświeżenie strony go nie zmienia. */
    @Transactional
    public AdminEnrollmentResponse enrollment(HttpServletRequest request) {
        AppUserPrincipal principal = pending(request);
        AdminTotp totp = totps.findByUserIdAndRevokedAtIsNull(principal.getId()).orElse(null);
        if (totp != null && totp.isConfirmed()) {
            throw ApiException.conflict("Aplikacja jest już połączona. Podaj kod, który pokazuje.");
        }
        if (totp == null) {
            totp = totps.save(new AdminTotp(principal.getId(), cipher.encrypt(Totp.newSecret())));
        }
        String secret = cipher.decrypt(totp.getSecretEncrypted());
        String uri = Totp.uri(ISSUER, principal.getUsername(), secret);
        return new AdminEnrollmentResponse(secret, uri, QrSvg.of(uri), principal.getUsername());
    }

    /** Kod z aplikacji: otwiera sesję panelu (pierwszy poprawny kod potwierdza też połączenie aplikacji). */
    @Transactional(noRollbackFor = ApiException.class)
    public void verifyCode(String code, HttpServletRequest request, HttpServletResponse response) {
        AppUserPrincipal principal = pending(request);
        Duration blocked = limits.adminCodeBlocked(principal.getUsername());
        if (!blocked.isZero()) {
            loginLog.record(principal.getUsername(), principal.getId(), LoginResult.CODE_BLOCKED);
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS,
                    "Za dużo błędnych kodów. Spróbuj ponownie za " + RateLimitFilter.seconds(blocked) + ".");
        }
        AdminTotp totp = totps.findByUserIdAndRevokedAtIsNull(principal.getId())
                .orElseThrow(() -> ApiException.conflict("Najpierw połącz aplikację uwierzytelniającą."));
        Instant now = Instant.now();
        OptionalLong step = Totp.verify(cipher.decrypt(totp.getSecretEncrypted()), code, now, totp.getLastStep());
        if (step.isEmpty()) {
            limits.adminCodeFailed(principal.getUsername());
            loginLog.record(principal.getUsername(), principal.getId(), LoginResult.BAD_CODE);
            log.warn("Błędny kod z aplikacji przy logowaniu do panelu administratora: {}", principal.getUsername());
            throw new ApiException(HttpStatus.UNAUTHORIZED, "Nieprawidłowy kod. Wpisz kod, który teraz pokazuje aplikacja.");
        }
        totp.used(step.getAsLong(), now);
        limits.adminCodeSucceeded(principal.getUsername());
        session.start(response, principal);
        loginLog.record(principal.getUsername(), principal.getId(), LoginResult.SUCCESS);
        log.info("Logowanie do panelu administratora: {}", principal.getUsername());
    }

    public void logout(HttpServletResponse response) {
        session.clear(response);
    }

    private AppUserPrincipal pending(HttpServletRequest request) {
        Jwt jwt = session.pending(request).orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
                "Logowanie wygasło. Podaj login i hasło jeszcze raz."));
        return accounts.principalOf(jwt).filter(AppUserPrincipal::isOwner)
                .orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED,
                        "Logowanie wygasło. Podaj login i hasło jeszcze raz."));
    }
}
