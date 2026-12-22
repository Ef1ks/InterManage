package com.intermanage.backend.bakery.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Mail w korespondencji z piekarnią: wysłany z aplikacji ({@code outgoing}) albo odebrany na skrzynce ofert.
 * {@code invoiceNumber}: faktura, której dotyczyły wysłane błędy; {@code sentBy}: kto wysłał z aplikacji.
 */
public record BakeryMailItem(UUID id, boolean outgoing, String fromAddress, String fromName, String toAddress,
        String subject, Instant date, String invoiceNumber, String sentBy, String attachments) {
}
