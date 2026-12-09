package com.intermanage.backend.intake.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Artykuł z kartoteki (ITM8) wybrany w podglądzie dla pozycji bez EAN-u. */
public record EntryArticleRequest(@NotBlank(message = "Wybierz artykuł") @Size(max = 13) String itm8) {
}
