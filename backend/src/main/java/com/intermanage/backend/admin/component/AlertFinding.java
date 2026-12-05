package com.intermanage.backend.admin.component;

import com.intermanage.backend.admin.entity.AlertRule;

/**
 * Jedno wykrycie reguły. {@code subject}: czego dotyczy (adres IP, login, zadanie, pusty dla całego serwera); po regule
 * i przedmiocie alert się nie dubluje. {@code link}: ścieżka w panelu z pasującymi wpisami.
 */
public record AlertFinding(AlertRule rule, String subject, String title, String detail, String link) {
}
