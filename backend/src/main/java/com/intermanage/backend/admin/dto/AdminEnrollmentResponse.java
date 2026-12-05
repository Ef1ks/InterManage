package com.intermanage.backend.admin.dto;

/**
 * Połączenie aplikacji uwierzytelniającej: {@code qrSvg} do zeskanowania albo {@code secret} do przepisania,
 * {@code uri} to ten sam adres {@code otpauth://} co w kodzie QR.
 */
public record AdminEnrollmentResponse(String secret, String uri, String qrSvg, String account) {
}
