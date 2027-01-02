package com.intermanage.backend.sales.controller;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.sales.dto.DepartmentGrowthReport;
import com.intermanage.backend.sales.service.DepartmentGrowthService;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Działy na tle sklepu (kafelek w Raportach): które działy rosną wyraźnie szybciej albo wolniej niż cały sklep i
 * dlaczego. Wyjaśnienia AI to też odczyt raportu (zapisują się tylko jako pamięć odpowiedzi modelu), więc wystarcza
 * {@code REPORT_DEPARTMENT_GROWTH:VIEW}.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/department-growth")
@PreAuthorize("hasAuthority('REPORT_DEPARTMENT_GROWTH:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
public class DepartmentGrowthController {

    private final DepartmentGrowthService service;

    public DepartmentGrowthController(DepartmentGrowthService service) {
        this.service = service;
    }

    public record NotesRequest(@NotNull @Size(max = DepartmentGrowthService.NOTE_BATCH) List<String> codes) {
    }

    @GetMapping
    public DepartmentGrowthReport report(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate previousFrom,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate previousTo,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate currentFrom,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate currentTo,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.report(storeId, principal.getId(),
                new DepartmentGrowthService.Periods(previousFrom, previousTo, currentFrom, currentTo));
    }

    /** Wyjaśnienia AI wybranych działów: zapisane od razu, brakujące jednym zapytaniem do modelu. */
    @PostMapping("/notes")
    public List<DepartmentGrowthReport.NoteItem> notes(@PathVariable UUID storeId,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate previousFrom,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate previousTo,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate currentFrom,
            @RequestParam @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate currentTo,
            @Valid @RequestBody NotesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.notes(storeId, principal.getId(),
                new DepartmentGrowthService.Periods(previousFrom, previousTo, currentFrom, currentTo),
                request.codes());
    }
}
