package com.intermanage.backend.agent.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.agent.dto.AgentApi;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.importguide.component.ReportSaveMacro;
import com.intermanage.backend.importguide.entity.ImportReportKind;
import com.intermanage.backend.importguide.service.ImportHistoryService;

/**
 * Czy dane sklepu są dziś aktualne: każdy codzienny raport z makra Mercalys, który sklep w ogóle wgrywa (wgrany w
 * ostatnich {@link #USED_WITHIN_DAYS} dniach), ma wgranie z dzisiaj (czas sklepu), bez względu na to, czy wgrał go
 * agent, czy przeglądarka. Agent (od 1.15.0) pokazuje wtedy raz dziennie powiadomienie przy zegarze, więc w sklepie
 * widać to bez otwierania przeglądarki. Odpytują to wszystkie komputery sklepu co najwyżej co minutę, więc wynik czeka
 * w pamięci {@link #CACHE}.
 */
@Service
public class AgentDataFreshnessService {

    /** Raport niewgrywany od tylu dni sklep pomija (np. lista dostawców w sklepie, który jej nie aktualizuje). */
    static final int USED_WITHIN_DAYS = 14;
    private static final Duration CACHE = Duration.ofSeconds(30);

    private record Cached(Instant at, AgentApi.DataUpdate value) {
    }

    private final ImportHistoryService history;
    private final Map<UUID, Cached> cache = new ConcurrentHashMap<>();

    public AgentDataFreshnessService(ImportHistoryService history) {
        this.history = history;
    }

    /** Dzisiejsze dane sklepu, gdy wszystkie raporty są już wgrane; inaczej {@code null}. */
    @Transactional(readOnly = true)
    public AgentApi.DataUpdate today(UUID storeId) {
        Instant now = Instant.now();
        Cached cached = cache.get(storeId);
        if (cached != null && cached.at().plus(CACHE).isAfter(now)) {
            return cached.value();
        }
        AgentApi.DataUpdate value = compute(storeId, now);
        cache.put(storeId, new Cached(now, value));
        return value;
    }

    /**
     * Codzienne raporty z makra, które sklep wgrywa (wgrane w ostatnich {@link #USED_WITHIN_DAYS} dniach), a dziś
     * (czas sklepu) jeszcze ich nie wgrał.
     */
    @Transactional(readOnly = true)
    public List<ImportReportKind> missingToday(UUID storeId, Instant now) {
        LocalDate today = now.atZone(StoreTime.ZONE).toLocalDate();
        Instant usedSince = today.minusDays(USED_WITHIN_DAYS).atStartOfDay(StoreTime.ZONE).toInstant();
        List<ImportReportKind> missing = new ArrayList<>();
        for (ImportReportKind kind : ReportSaveMacro.MACRO_REPORTS) {
            List<ImportHistoryService.ImportedFile> latest = history.recent(storeId, kind, 1);
            if (!latest.isEmpty() && !latest.getFirst().importedAt().isBefore(usedSince)
                    && latest.getFirst().importedAt().atZone(StoreTime.ZONE).toLocalDate().isBefore(today)) {
                missing.add(kind);
            }
        }
        return missing;
    }

    /** Stan danych sklepu w chwili {@code now}, bez pamięci podręcznej. */
    @Transactional(readOnly = true)
    public AgentApi.DataUpdate compute(UUID storeId, Instant now) {
        LocalDate today = now.atZone(StoreTime.ZONE).toLocalDate();
        Instant usedSince = today.minusDays(USED_WITHIN_DAYS).atStartOfDay(StoreTime.ZONE).toInstant();
        List<String> reports = new ArrayList<>();
        Instant completedAt = null;
        for (ImportReportKind kind : ReportSaveMacro.MACRO_REPORTS) {
            List<ImportHistoryService.ImportedFile> latest = history.recent(storeId, kind, 1);
            if (latest.isEmpty() || latest.getFirst().importedAt().isBefore(usedSince)) {
                continue;
            }
            Instant importedAt = latest.getFirst().importedAt();
            if (importedAt.atZone(StoreTime.ZONE).toLocalDate().isBefore(today)) {
                return null;
            }
            reports.add(ReportSaveMacro.title(kind));
            if (completedAt == null || importedAt.isAfter(completedAt)) {
                completedAt = importedAt;
            }
        }
        return reports.isEmpty() ? null : new AgentApi.DataUpdate(today, completedAt, reports);
    }
}
