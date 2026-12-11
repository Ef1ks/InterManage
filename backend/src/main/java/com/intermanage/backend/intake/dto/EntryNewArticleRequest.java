package com.intermanage.backend.intake.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Nowy artykuł z EAN-em z opakowania dla pozycji podglądu, której AI nie znalazło artykułu albo dało zły. */
public record EntryNewArticleRequest(@NotBlank(message = "Wpisz EAN z opakowania") @Size(max = 20) String ean) {
}
