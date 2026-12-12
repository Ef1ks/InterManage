package com.intermanage.backend.sales.dto;

import java.time.Instant;
import java.util.UUID;

import com.intermanage.backend.sales.entity.ArticleExclusionReason;

/** Artykuł zdjęty z raportu stanów z powodem, kto i kiedy. */
public record ReportExcludedArticleItem(UUID id, String itm8, String ean, String name, String brand,
        ArticleExclusionReason reason, String excludedBy, Instant excludedAt) {
}
