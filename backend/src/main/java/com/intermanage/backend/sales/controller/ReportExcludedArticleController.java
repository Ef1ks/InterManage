package com.intermanage.backend.sales.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.sales.dto.ReportExcludeArticlesRequest;
import com.intermanage.backend.sales.dto.ReportExcludedArticleItem;
import com.intermanage.backend.sales.entity.ArticleExclusionReport;
import com.intermanage.backend.sales.service.ReportArticleExclusionService;

import jakarta.validation.Valid;

/**
 * Artykuły zdjęte z raportu stanów ({@code NEGATIVE_STOCK}: zrobione / nie poprawiamy, {@code ZERO_STOCK}:
 * zablokowane). Lista i oznaczanie to praca raportem, więc wystarcza {@code SALES:VIEW}: każdy pracownik z
 * dostępem do raportu oznacza artykuły.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/excluded-articles/{report}")
public class ReportExcludedArticleController {

    private static final String VIEW =
            "hasAuthority(#report.module().name() + ':VIEW') and @storeAccess.canAccess(authentication, #storeId)";

    private final ReportArticleExclusionService exclusions;

    public ReportExcludedArticleController(ReportArticleExclusionService exclusions) {
        this.exclusions = exclusions;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public List<ReportExcludedArticleItem> list(@PathVariable UUID storeId,
            @PathVariable ArticleExclusionReport report) {
        return exclusions.list(storeId, report);
    }

    @PostMapping
    @PreAuthorize(VIEW)
    public List<ReportExcludedArticleItem> exclude(@PathVariable UUID storeId,
            @PathVariable ArticleExclusionReport report, @Valid @RequestBody ReportExcludeArticlesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return exclusions.exclude(storeId, report, request.itm8s(), request.reason(), principal.getId());
    }

    @DeleteMapping("/{id}")
    @PreAuthorize(VIEW)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void remove(@PathVariable UUID storeId, @PathVariable ArticleExclusionReport report,
            @PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        exclusions.remove(storeId, report, id, principal.getId());
    }
}
