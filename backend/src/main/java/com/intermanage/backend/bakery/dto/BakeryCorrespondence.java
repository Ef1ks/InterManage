package com.intermanage.backend.bakery.dto;

import java.util.List;

/**
 * Korespondencja z piekarnią z ostatnich {@code days} dni, od najnowszej. {@code email}: adres piekarni do reklamacji;
 * {@code mailbox}: skrzynka, z której idą maile ({@code null}: wysyłka nie jest ustawiona); {@code inbox}: czy
 * skrzynka jest czytana (bez tego nie przyjdą odpowiedzi).
 */
public record BakeryCorrespondence(String email, String mailbox, boolean inbox, int days, List<BakeryMailItem> mails) {
}
