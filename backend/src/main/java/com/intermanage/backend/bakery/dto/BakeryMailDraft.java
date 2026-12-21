package com.intermanage.backend.bakery.dto;

/**
 * Mail z błędami faktury do wysłania (pracownik go poprawia przed wysłaniem). {@code to}: e-mail piekarni do
 * reklamacji ({@code null}, gdy nie ma); {@code errors}: ile pozycji opisano.
 */
public record BakeryMailDraft(String to, String subject, String body, int errors) {
}
