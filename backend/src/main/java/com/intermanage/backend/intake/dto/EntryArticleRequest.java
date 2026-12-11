package com.intermanage.backend.intake.dto;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Size;

/**
 * Artykuł wybrany w podglądzie dla pozycji: z kartoteki po ITM8 albo, bez ITM8, po EAN-ie (też artykuł wprowadzony do
 * programu sklepu, który czeka na raport kartoteki).
 */
public record EntryArticleRequest(@Size(max = 13) String itm8, @Size(max = 20) String ean) {

    @AssertTrue(message = "Wybierz artykuł")
    public boolean isChosen() {
        return (itm8 != null && !itm8.isBlank()) || (ean != null && !ean.isBlank());
    }
}
