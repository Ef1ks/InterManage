package com.intermanage.backend.sales.dto;

import java.util.List;

import com.intermanage.backend.sales.entity.ArticleExclusionReason;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Artykuły (ITM8) do zdjęcia z raportu z jednym powodem. */
public record ReportExcludeArticlesRequest(
        @NotEmpty(message = "Wskaż artykuły")
        @Size(max = 5000, message = "Za dużo artykułów naraz") List<String> itm8s,
        @NotNull(message = "Wybierz powód") ArticleExclusionReason reason) {
}
