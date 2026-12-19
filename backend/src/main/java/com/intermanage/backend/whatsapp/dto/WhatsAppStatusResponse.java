package com.intermanage.backend.whatsapp.dto;

import java.time.Instant;

/**
 * Powiadomienia WhatsApp sklepu. {@code configured}: serwer ma połączenie z serwisem WhatsApp (beta nie ma).
 * {@code state}: DISCONNECTED, CONNECTING, QR (kod do zeskanowania w {@code qr}, obraz data:), CONNECTED, ERROR albo
 * UNAVAILABLE (serwis nie odpowiada). {@code waiting}: dostawy w kolejce; {@code lastSentAt} i {@code lastError}
 * dotyczą ostatniej zgłoszonej dostawy.
 */
public record WhatsAppStatusResponse(boolean configured, String state, String qr, String phone, String name,
        String error, String groupId, String groupName, boolean enabled, long waiting, Instant lastSentAt,
        String lastError) {
}
