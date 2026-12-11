package com.intermanage.backend.admin.component;

import java.time.Instant;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.stereotype.Component;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import com.intermanage.backend.admin.entity.LoginChannel;
import com.intermanage.backend.admin.entity.LoginLogEntry;
import com.intermanage.backend.admin.entity.LoginResult;

import jakarta.servlet.http.HttpServletRequest;

/**
 * Próby logowania w logach panelu administratora (hasło w sklepie, w aplikacji mobilnej, przy przełączaniu kont, do
 * panelu i kod z aplikacji). Adres IP i przeglądarka z bieżącego żądania, kanał ze ścieżki.
 */
@Component
public class LoginLog {

    private final AdminLogBuffer buffer;

    public LoginLog(AdminLogBuffer buffer) {
        this.buffer = buffer;
    }

    public void record(String username, UUID userId, LoginResult result) {
        HttpServletRequest request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a
                ? a.getRequest() : null;
        record(request == null ? LoginChannel.OTHER : channelOf(request.getRequestURI()), username, userId, result);
    }

    public void record(LoginChannel channel, String username, UUID userId, LoginResult result) {
        HttpServletRequest request = RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes a
                ? a.getRequest() : null;
        buffer.login(new LoginLogEntry(Instant.now(), channel, result, username, userId,
                request == null ? null : request.getRemoteAddr(),
                request == null ? null : request.getHeader(HttpHeaders.USER_AGENT)));
    }

    static LoginChannel channelOf(String path) {
        if (path == null) {
            return LoginChannel.OTHER;
        }
        return switch (path) {
            case "/api/auth/login" -> LoginChannel.WEB;
            case "/api/auth/mobile/login" -> LoginChannel.MOBILE;
            case "/api/admin/auth/login" -> LoginChannel.ADMIN;
            case "/api/admin/auth/code" -> LoginChannel.ADMIN_CODE;
            // Drugi krok logowania (kod weryfikacji dwuetapowej) liczy się do kanału pierwszego.
            default -> path.startsWith("/api/auth/accounts") ? LoginChannel.SWITCH
                    : path.startsWith("/api/auth/login/") ? LoginChannel.WEB
                    : path.startsWith("/api/auth/mobile/login/") ? LoginChannel.MOBILE : LoginChannel.OTHER;
        };
    }
}
