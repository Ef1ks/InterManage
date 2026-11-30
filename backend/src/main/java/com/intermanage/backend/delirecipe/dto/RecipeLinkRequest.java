package com.intermanage.backend.delirecipe.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Przypięcie nazwy wyrobu albo składnika do artykułu kartoteki. */
public record RecipeLinkRequest(@NotBlank @Size(max = 200) String name, @NotBlank @Size(max = 20) String itm8) {
}
