package com.intermanage.backend.market.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Logowanie sklepu do programu Market. Puste {@code password} zostawia zapisane hasło. Login i hasło idą do linii makra,
 * więc bez końców linii, a login także bez {@code |}.
 */
public record MarketAccountRequest(
        @NotBlank(message = "Podaj login do Marketu") @Size(max = 100)
        @Pattern(regexp = "[^|\r\n]*", message = "Nieprawidłowy login") String login,
        @Size(max = 200) @Pattern(regexp = "[^\r\n]*", message = "Nieprawidłowe hasło") String password) {
}
