package com.intermanage.backend.agent.service;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.agent.component.PortableHistory;
import com.intermanage.backend.agent.component.SlowComputer;
import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.agent.entity.AgentMacroJob;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.agent.repository.AgentMacroJobRepository;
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
 * patrzy na pliki w folderze, a serwer folderów nie widzi. Przy dokończeniu nieudanej aktualizacji ({@code jobId}) to
 * jej raporty niewgrane od zlecenia: multikody po dopięciu kodów były już wgrane rano, a i tak trzeba je pobrać.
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
    private final AgentMacroJobRepository jobs;

    public AgentDataUpdateService(AgentMacroService macros, ReportMacroService reportMacros,
            ImportHistoryService history, StoreAgentRepository agents, StoreFileLocationService locations,
            AgentMacroJobRepository jobs) {
        this.jobs = jobs;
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
        AgentMacroJob failed = request.mode() == AgentMacroApi.DataUpdateMode.MISSING && request.jobId() != null
                ? jobs.findByIdAndStoreId(request.jobId(), storeId)
                        .filter(job -> job.getKind() == AgentMacroKind.DATA_UPDATE)
                        .orElseThrow(() -> ApiException.notFound("Nie znaleziono tej aktualizacji danych"))
                : null;
        List<ImportReportKind> kinds = switch (request.mode()) {
            case ALL -> ReportSaveMacro.MACRO_REPORTS;
            case MISSING -> failed != null ? notImportedSince(storeId, failed) : notImportedToday(storeId);
            case SELECTED -> selected(request.kinds());
        };
        if (kinds.isEmpty()) {
            throw request.mode() == AgentMacroApi.DataUpdateMode.MISSING
                    ? ApiException.conflict(failed != null ? "Wszystkie raporty z tej aktualizacji są już wgrane"
                            : "Wszystkie raporty są już dziś wgrane")
                    : ApiException.badRequest("Zaznacz raporty do aktualizacji");
        }
        int mercalys = mercalys(storeId);
        ReportMacroResponse macro = reportMacros.build(storeId, kinds, mercalys);
        if (macro.reports().isEmpty()) {
            throw ApiException.conflict("Raporty do aktualizacji nie mają ustawień makra (ścieżka zapisu z Mercalys) "
                    + "w ustawieniach importu");
        }
        // Jeden raport (np. „Multikody po dopięciu kodów”) zostaje pod swoją nazwą.
        String title = failed != null && failed.getItemCount() == 1 ? failed.getTitle() : switch (request.mode()) {
            case ALL -> "Aktualizuj wszystkie raporty";
            case MISSING -> "Aktualizuj brakujące raporty";
            case SELECTED -> "Aktualizuj wybrane raporty";
        } + " ("
                + macro.reports().size() + (mercalys > 1 ? ", " + mercalys + " Mercalys" : "") + ")";
        return macros.dataUpdate(storeId, title, macro.macro(), macro.reports().size(), request.agentId(), userId);
    }

    /**
     * Codzienna aktualizacja zlecona przez serwer ({@link DailyDataUpdateService}): raporty {@code kinds}, bez osoby.
     * Pusta odpowiedź = raporty nie mają ustawień makra.
     */
    @Transactional
    public Optional<AgentMacroApi.Job> daily(UUID storeId, List<ImportReportKind> kinds) {
        int mercalys = mercalys(storeId);
        ReportMacroResponse macro = reportMacros.build(storeId, kinds, mercalys);
        if (macro.reports().isEmpty()) {
            return Optional.empty();
        }
        String title = "Codzienna aktualizacja danych (" + macro.reports().size()
                + (mercalys > 1 ? ", " + mercalys + " Mercalys" : "") + ")";
        return Optional.of(macros.dataUpdate(storeId, title, macro.macro(), macro.reports().size(), null, null));
    }

    /**
     * Same multikody po dopięciu kodów w Mercalys (makro {@code CODE_LINK}, {@code afterJobId}), bez osoby, na tym
     * samym komputerze. Pusta odpowiedź = raport nie ma ustawień makra albo takie zlecenie już czeka w kolejce
     * (pobierze też te kody).
     */
    @Transactional
    public Optional<AgentMacroApi.Job> productCodes(UUID storeId, UUID afterJobId) {
        if (jobs.findPending(storeId).stream().anyMatch(job -> job.getStatus() == AgentMacroStatus.QUEUED
                && AgentMacroService.PRODUCT_CODES_REFERENCE.equals(job.getReference()))) {
            return Optional.empty();
        }
        ReportMacroResponse macro = reportMacros.build(storeId, List.of(ImportReportKind.PRODUCT_CODES), 1);
        if (macro.reports().isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(macros.productCodes(storeId, "Multikody po dopięciu kodów", macro.macro(), afterJobId));
    }

    /** Makro aktualizacji, którą agent robi sam przy starcie komputera: poza kolejką, więc z wyjściem z historii tutaj. */
    public ReportMacroResponse startupMacro(UUID storeId, List<ImportReportKind> kinds, int mercalys,
            boolean slowComputer) {
        ReportMacroResponse macro = reportMacros.build(storeId, kinds, mercalys);
        return new ReportMacroResponse(
                SlowComputer.waitLonger(PortableHistory.leaveFirst(macro.macro()), slowComputer),
                macro.openLine(), macro.reports(), macro.skipped(), macro.files(), macro.playerVersion());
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

    /** Zaznaczone raporty z makra, w kolejności makra (inne rodzaje są pomijane). */
    private static List<ImportReportKind> selected(List<ImportReportKind> kinds) {
        if (kinds == null) {
            return List.of();
        }
        return ReportSaveMacro.MACRO_REPORTS.stream().filter(kinds::contains).toList();
    }

    /** Raporty nieudanej aktualizacji, których nie wgrano od jej zlecenia. */
    private List<ImportReportKind> notImportedSince(UUID storeId, AgentMacroJob failed) {
        Instant since = failed.getCreatedAt();
        return ReportSaveMacro.reportsIn(failed.getMacro()).stream()
                .filter(kind -> history.recent(storeId, kind, 1).stream()
                        .noneMatch(file -> file.importedAt().isAfter(since)))
                .toList();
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
