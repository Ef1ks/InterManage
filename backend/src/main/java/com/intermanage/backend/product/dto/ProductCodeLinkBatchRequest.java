package com.intermanage.backend.product.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/** Kilka kodów zatwierdzonych jednym „Tak”: wszystkie idą do jednego makra dopięcia. */
public record ProductCodeLinkBatchRequest(
        @NotEmpty(message = "Podaj kody do dopięcia")
        @Size(max = 50, message = "Naraz można dopiąć najwyżej 50 kodów")
        List<@Valid ProductCodeLinkRequest> codes) {
}
