package com.intermanage.backend.ai.service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeSet;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.ai.component.AiPrices;
import com.intermanage.backend.ai.dto.AiUsageReport;
import com.intermanage.backend.ai.repository.AiUsageRepository;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.component.StoreTime;

@Service
@Transactional(readOnly = true)
public class AiUsageService {

    private final AiUsageRepository usages;

    public AiUsageService(AiUsageRepository usages) {
        this.usages = usages;
    }

    /** Zużycie sklepu w dniach {@code from}..{@code to} (czas sklepu), najwyżej 366 dni. */
    public AiUsageReport report(UUID storeId, LocalDate from, LocalDate to) {
        ReportPeriod.check(from, to);
        // Cena modelu zmienia się z dniem, więc okres liczymy w kawałkach między zmianami cennika.
        TreeSet<LocalDate> starts = new TreeSet<>(AiPrices.changes().stream()
                .filter(day -> day.isAfter(from) && !day.isAfter(to)).toList());
        starts.add(from);
        Map<String, AiUsageReport.Row> byModel = new HashMap<>();
        for (LocalDate start : starts) {
            LocalDate next = starts.higher(start);
            LocalDate end = next != null ? next : to.plusDays(1);
            usages.sumByModel(storeId, start.atStartOfDay(StoreTime.ZONE).toInstant(),
                    end.atStartOfDay(StoreTime.ZONE).toInstant()).stream()
                    .map(row -> new AiUsageReport.Row(row.getModel(), row.getFeature(), row.getRequests(),
                            row.getPromptTokens(), row.getOutputTokens(), row.getThoughtTokens(),
                            row.getCachedTokens(), row.getTotalTokens(),
                            AiPrices.cost(row.getModel(), start, row.getPromptTokens(), row.getCachedTokens(),
                                    row.getOutputTokens() + row.getThoughtTokens())))
                    .forEach(row -> byModel.merge(row.model() + ":" + row.feature(), row, AiUsageService::add));
        }
        List<AiUsageReport.Row> rows = byModel.values().stream()
                .sorted(Comparator.comparingLong(AiUsageReport.Row::totalTokens).reversed()).toList();
        AiUsageReport.Totals total = new AiUsageReport.Totals(
                rows.stream().mapToLong(AiUsageReport.Row::requests).sum(),
                rows.stream().mapToLong(AiUsageReport.Row::promptTokens).sum(),
                rows.stream().mapToLong(AiUsageReport.Row::outputTokens).sum(),
                rows.stream().mapToLong(AiUsageReport.Row::thoughtTokens).sum(),
                rows.stream().mapToLong(AiUsageReport.Row::cachedTokens).sum(),
                rows.stream().mapToLong(AiUsageReport.Row::totalTokens).sum(),
                rows.stream().map(AiUsageReport.Row::costUsd).filter(Objects::nonNull)
                        .reduce(BigDecimal.ZERO, BigDecimal::add));
        return new AiUsageReport(from, to, rows, total);
    }

    private static AiUsageReport.Row add(AiUsageReport.Row a, AiUsageReport.Row b) {
        return new AiUsageReport.Row(a.model(), a.feature(), a.requests() + b.requests(),
                a.promptTokens() + b.promptTokens(), a.outputTokens() + b.outputTokens(),
                a.thoughtTokens() + b.thoughtTokens(), a.cachedTokens() + b.cachedTokens(),
                a.totalTokens() + b.totalTokens(),
                a.costUsd() == null || b.costUsd() == null ? null : a.costUsd().add(b.costUsd()));
    }
}
