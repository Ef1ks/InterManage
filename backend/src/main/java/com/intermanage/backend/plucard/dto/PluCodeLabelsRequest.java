package com.intermanage.backend.plucard.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Cenówki założonych kodów PLU: po jednej na zlecenie, wszystkie w jednym pliku. */
public record PluCodeLabelsRequest(
        @NotEmpty(message = "Podaj zlecenia")
        @Size(max = 50, message = "Naraz można utworzyć najwyżej 50 cenówek")
        List<@NotNull UUID> ids) {
}
