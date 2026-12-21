package com.intermanage.backend.bakery.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Size;

/** E-mail piekarni do reklamacji (pusty usuwa); trafia do kontaktów dostawcy jako „reklamacje”. */
public record BakerySupplierEmailRequest(
        @Email(message = "To nie wygląda na adres e-mail") @Size(max = 200, message = "Maksymalnie 200 znaków")
        String email) {
}
