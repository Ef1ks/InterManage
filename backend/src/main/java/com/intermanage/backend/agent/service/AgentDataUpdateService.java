package com.intermanage.backend.agent.service;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.repository.StoreAgentRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.importguide.component.ReportSaveMacro;
import com.intermanage.backend.importguide.dto.ReportMacroResponse;
import com.intermanage.backend.importguide.entity.ImportReportKind;
import com.intermanage.backend.importguide.service.ImportHistoryService;
import com.intermanage.backend.importguide.service.ReportMacroService;
import com.intermanage.backend.store.service.StoreFileLocationService;

/**
 * Aktualizacja danych z Mercalys zlecona ze strony, jako zwykłe makro na komputerze sklepu: makro składa serwer (to
 * samo co „Zaktualizuj wszystkie pliki” w Imporcie danych), agent tylko je odtwarza, a zapisane raporty wgrywa
 * z pilnowanych folderów jak każdy plik. Nie wymaga nowej wersji agenta.
 *
 * Na ilu Mercalys naraz ({@code #LANES}, AutoJob od 0.73; starszy robi raporty po kolei) mówi ustawienie sklepu
 * {@link #MERCALYS_KEY} ze ścieżek sklepu (1-3, bez niego 1), bo ustawienie agenta zna tylko komputer. To samo
 * ustawienie, gdy jest, nadpisuje liczbę, którą agent podaje przy własnej aktualizacji ({@code report-macro}).
 *
 * „Brakujące” to raporty, których sklep dziś jeszcze nie wgrał (agentem albo z przeglądarki); agent przy starcie
 * patrzy na pliki w folderze, a serwer folderów nie widzi.
 */
@Service
public class AgentDataUpdateService {

    /** Ścieżka sklepu z liczbą Mercalys naraz dla aktualizacji ze strony (1-3). */
    public static final String MERCALYS_KEY = "import:mercalys";

    private final AgentMacroService macros;
    private final ReportMacroService reportMacros;
    private final ImportHistoryService history;
    private final StoreAgentRepository agents;
    private final StoreFileLocationService locations;

    public AgentDataUpdateService(AgentMacroService macros, ReportMacroService reportMacros,
            ImportHistoryService history, StoreAgentRepository agents, StoreFileLocationService locations) {
        this.locations = locations;
        this.macros = macros;
        this.reportMacros = reportMacros;
        this.history = history;
        this.agents = agents;
    }

    @Transactional
    public AgentMacroApi.Job request(UUID storeId, AgentMacroApi.DataUpdateRequest request, UUID userId) {
        if (agents.isUpdating(storeId)) {
            throw ApiException.conflict("Dane z Mercalys już się aktualizują na komputerze sklepu");
        }
        boolean missing = request.mode() == AgentMacroApi.DataUpdateMode.MISSING;
        List<ImportReportKind> kinds = missing ? notImportedToday(storeId) : ReportSaveMacro.MACRO_REPORTS;
        if (kinds.isEmpty()) {
            throw ApiException.conflict("Wszystkie raporty są już dziś wgrane");
        }
        int mercalys = mercalys(storeId);
        ReportMacroResponse macro = reportMacros.build(storeId, kinds, mercalys);
        if (macro.reports().isEmpty()) {
            throw ApiException.conflict("Raporty do aktualizacji nie mają ustawień makra (ścieżka zapisu z Mercalys) "
                    + "w ustawieniach importu");
        }
        String title = (missing ? "Aktualizuj brakujące raporty" : "Aktualizuj wszystkie raporty") + " ("
                + macro.reports().size() + (mercalys > 1 ? ", " + mercalys + " Mercalys" : "") + ")";
        return macros.dataUpdate(storeId, title, macro.macro(), macro.reports().size(), request.agentId(), userId);
    }

    /** Liczba Mercalys naraz dla aktualizacji ze strony: ustawienie sklepu, bez niego 1. */
    private int mercalys(UUID storeId) {
        return imposedMercalys(storeId).orElse(1);
    }

    /**
     * Liczba Mercalys naraz narzucona wszystkim komputerom sklepu (Ustawienia sklepu → Agent sklepu); pusta = każdy
     * komputer bierze swoją z ustawień agenta.
     */
    @Transactional(readOnly = true)
    public Optional<Integer> imposedMercalys(UUID storeId) {
        String value = locations.get(storeId).locations().get(MERCALYS_KEY);
        if (value == null || value.isBlank()) {
            return Optional.empty();
        }
        try {
            return Optional.of(Math.clamp(Integer.parseInt(value.strip()), 1, ReportSaveMacro.MAX_LANES));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /** Raporty z makra, których dziś (czas sklepu) jeszcze nie wgrano. */
    private List<ImportReportKind> notImportedToday(UUID storeId) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        return ReportSaveMacro.MACRO_REPORTS.stream()
                .filter(kind -> history.recent(storeId, kind, 1).stream()
                        .noneMatch(file -> !file.importedAt().atZone(StoreTime.ZONE).toLocalDate().isBefore(today)))
                .toList();
    }
}
