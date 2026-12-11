package com.intermanage.backend;

import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;

import com.intermanage.backend.auth.service.AccountMailer;

/** Zapamiętuje ostatni link (aktywacja, nowe hasło) i kod weryfikacji wysłane na dany adres, żeby testy mogły go „kliknąć”. */
public class RecordingAccountMailer implements AccountMailer {

    private final Map<String, String> lastLinkByEmail = new ConcurrentHashMap<>();
    private final Map<String, String> lastCodeByEmail = new ConcurrentHashMap<>();

    @Override
    public void sendActivationLink(String email, String displayName, String username, String activationLink,
            Instant expiresAt) {
        lastLinkByEmail.put(email, activationLink);
    }

    @Override
    public void sendPasswordResetLink(String email, String displayName, String username, String resetLink,
            Instant expiresAt) {
        lastLinkByEmail.put(email, resetLink);
    }

    @Override
    public void sendTwoFactorCode(String email, String displayName, String code, boolean setup, Instant expiresAt) {
        lastCodeByEmail.put(email, code);
    }

    public String lastCodeFor(String email) {
        String code = lastCodeByEmail.get(email);
        if (code == null) {
            throw new IllegalStateException("Nie wysłano kodu na " + email);
        }
        return code;
    }

    public boolean hasLinkFor(String email) {
        return lastLinkByEmail.containsKey(email);
    }

    public String lastTokenFor(String email) {
        String link = lastLinkByEmail.get(email);
        if (link == null) {
            throw new IllegalStateException("Nie wysłano linku na " + email);
        }
        return link.substring(link.indexOf("token=") + "token=".length());
    }

    @TestConfiguration(proxyBeanMethods = false)
    public static class Config {

        @Bean
        @Primary
        RecordingAccountMailer recordingAccountMailer() {
            return new RecordingAccountMailer();
        }
    }
}
