package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.agent.dto.AgentApi;
import com.intermanage.backend.agent.service.AgentDataFreshnessService;
import com.intermanage.backend.importguide.entity.ImportReportKind;
import com.intermanage.backend.importguide.service.ImportHistoryService;
import com.intermanage.backend.importguide.service.ImportHistoryService.ImportedFile;

/** Powiadomienie agenta „dane aktualne”: wszystkie raporty, które sklep wgrywa, mają wgranie z dzisiaj. */
class AgentDataFreshnessTests {

    private static final UUID STORE = UUID.randomUUID();
    /** 1.12.2026, 9:30 w Polsce. */
    private static final Instant NOW = Instant.parse("2026-12-01T08:30:00Z");

    private static AgentDataFreshnessService service(Map<ImportReportKind, Instant> imported) {
        ImportHistoryService history = mock(ImportHistoryService.class);
        when(history.recent(any(), any(), anyInt())).thenAnswer(call -> {
            Instant at = imported.get(call.<ImportReportKind>getArgument(1));
            return at == null ? List.of() : List.of(new ImportedFile("raport.xlsx", at));
        });
        return new AgentDataFreshnessService(history);
    }

    @Test
    void allReportsImportedTodayMeanDataIsUpToDate() {
        AgentApi.DataUpdate update = service(Map.of(
                ImportReportKind.PRODUCTS, Instant.parse("2026-12-01T05:10:00Z"),
                ImportReportKind.SALES, Instant.parse("2026-12-01T06:12:00Z"),
                ImportReportKind.DOCUMENTS, Instant.parse("2026-12-01T05:40:00Z"))).compute(STORE, NOW);

        assertThat(update).isNotNull();
        assertThat(update.date()).isEqualTo(LocalDate.of(2026, 12, 1));
        assertThat(update.completedAt()).isEqualTo(Instant.parse("2026-12-01T06:12:00Z"));
        assertThat(update.reports()).containsExactly("Baza danych", "Raport sprzedaży", "Raport dokumentów");
    }

    @Test
    void reportFromYesterdayMeansNotYet() {
        assertThat(service(Map.of(
                ImportReportKind.PRODUCTS, Instant.parse("2026-12-01T05:10:00Z"),
                // 30.11 o 23:30 w Polsce, czyli wczoraj, choć w UTC to 30.11 22:30.
                ImportReportKind.SALES, Instant.parse("2026-11-30T22:30:00Z"))).compute(STORE, NOW)).isNull();
    }

    @Test
    void reportNotImportedForTwoWeeksIsSkippedAndNoReportsAtAllMeanNothing() {
        assertThat(service(Map.of(
                ImportReportKind.PRODUCTS, Instant.parse("2026-12-01T05:10:00Z"),
                ImportReportKind.SUPPLIERS, Instant.parse("2026-11-10T08:00:00Z"))).compute(STORE, NOW).reports())
                .containsExactly("Baza danych");
        assertThat(service(Map.of()).compute(STORE, NOW)).isNull();
    }
}
