package com.intermanage.backend.sales.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Size;

/**
 * Przypisanie artykułów sklepu do kategorii: każdy artykuł ma swoją kategorię docelową, więc „Cofnij” odsyła każdy tam,
 * gdzie był. Bez {@code categoryId} {@code shortDate} przenosi artykuł do krótkiego terminu (true) albo do „Do
 * sprawdzenia” (false), a puste zdejmuje przypisanie: o krótkim terminie decyduje rotacja.
 */
public record MissingAssortmentAssignRequest(@NotEmpty @Size(max = 5000) List<@Valid Item> items) {

    public record Item(@NotBlank String itm8, UUID categoryId, Boolean shortDate) {
    }
}
