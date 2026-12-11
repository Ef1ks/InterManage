package com.intermanage.backend.auth.dto;

/**
 * Połączenie aplikacji uwierzytelniającej: {@code qrSvg} do zeskanowania albo {@code secret} do przepisania,
 * {@code uri} to ten sam adres {@code otpauth://} co w kodzie QR.
 */
public record TotpSetupResponse(String secret, String uri, String qrSvg, String account) {
}
