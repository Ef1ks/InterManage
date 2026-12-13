package com.intermanage.backend.offer.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Nowa hurtownia na liście: pełny adres nadawcy albo domena z małpą (@hurtownia.pl) i nazwa na liście ofert. */
public record OfferSenderRequest(
        @NotBlank(message = "Wpisz adres e-mail albo domenę hurtowni") @Size(max = 320) String address,
        @NotBlank(message = "Wpisz nazwę hurtowni") @Size(max = 200, message = "Nazwa może mieć najwyżej 200 znaków") String name) {
}
