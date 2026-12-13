package com.intermanage.backend.offer.dto;

import java.time.Instant;

/**
 * Nadawca spoza listy hurtowni, który w ostatnich 30 dniach przysłał mail z plikiem .txt (do dopisania jednym
 * kliknięciem): ile takich maili i ostatni temat.
 */
public record UnknownOfferSender(String address, String name, int mails, String lastSubject, Instant lastSentAt) {
}
