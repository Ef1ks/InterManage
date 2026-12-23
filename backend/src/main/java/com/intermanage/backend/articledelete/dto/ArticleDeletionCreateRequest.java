package com.intermanage.backend.articledelete.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/** „Tak, usuń” pod propozycjami asystenta. */
public record ArticleDeletionCreateRequest(
        @NotEmpty(message = "Podaj artykuły")
        @Size(max = 20, message = "Naraz można usunąć najwyżej 20 artykułów") List<@Valid Item> items) {

    /** {@code linkTo}: artykuł, do którego po usunięciu dopinają się {@code linkCodes}; puste = samo usunięcie. */
    public record Item(
            UUID proposalId,
            @NotBlank(message = "Podaj artykuł") @Size(max = 14, message = "Kod ma najwyżej 14 cyfr") String code,
            @Size(max = 14, message = "Kod ma najwyżej 14 cyfr") String linkTo,
            @Size(max = 200, message = "Naraz można dopiąć najwyżej 200 kodów")
            List<@NotBlank(message = "Podaj kod EAN") String> linkCodes) {
    }
}
