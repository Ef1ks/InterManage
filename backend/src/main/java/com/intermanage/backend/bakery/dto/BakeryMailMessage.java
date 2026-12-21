package com.intermanage.backend.bakery.dto;

/** Cały mail z korespondencji: nagłówek i treść tekstowa (z HTML-a bez znaczników, gdy mail nie ma tekstu). */
public record BakeryMailMessage(BakeryMailItem mail, String text) {
}
