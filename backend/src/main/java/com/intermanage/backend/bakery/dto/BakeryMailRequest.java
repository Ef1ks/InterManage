package com.intermanage.backend.bakery.dto;

import java.util.UUID;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Mail do piekarni. {@code invoiceId}: faktura, której dotyczą błędy (po wysłaniu czeka na korektę);
 * {@code replyToId}: mail od piekarni, na który to odpowiedź.
 */
public record BakeryMailRequest(
        @NotBlank(message = "Podaj adres piekarni") @Email(message = "To nie wygląda na adres e-mail")
        @Size(max = 200, message = "Maksymalnie 200 znaków") String to,
        @NotBlank(message = "Podaj temat") @Size(max = 300, message = "Maksymalnie 300 znaków") String subject,
        @NotBlank(message = "Wpisz treść") @Size(max = 20000, message = "Maksymalnie 20000 znaków") String body,
        UUID invoiceId, UUID replyToId) {
}
