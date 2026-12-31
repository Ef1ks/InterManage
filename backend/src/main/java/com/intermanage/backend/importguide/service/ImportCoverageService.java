package com.intermanage.backend.importguide.service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.document.repository.DocumentImportRepository;
import com.intermanage.backend.importguide.dto.ImportCoverage;
import com.intermanage.backend.importguide.dto.ImportCoverage.DateRange;
import com.intermanage.backend.sales.repository.SalesImportRepository;

/**
 * Które dni sklep ma już z raportów sprzedaży i dokumentów. Liczą się okresy wgranych raportów, a nie dni z danymi:
 * dzień zamknięty (święto) nie ma sprzedaży, ale raport go objął, więc nie trzeba go drukować ponownie.
 */
@Service
public class ImportCoverageService {

    private final SalesImportRepository salesImports;
    private final DocumentImportRepository documentImports;

    public ImportCoverageService(SalesImportRepository salesImports, DocumentImportRepository documentImports) {
        this.salesImports = salesImports;
        this.documentImports = documentImports;
    }

    @Transactional(readOnly = true)
    public ImportCoverage coverage(UUID storeId) {
        List<DateRange> sales = new ArrayList<>();
        for (SalesImportRepository.CoveredPeriod period : salesImports.findCoveredPeriods(storeId)) {
            sales.add(completeDays(period.getPeriodFrom(), period.getPeriodTo(), period.getReportGeneratedAt(),
                    period.getImportedAt()));
        }
        List<DateRange> documents = documentImports.findCoveredPeriods(storeId).stream()
                .map(period -> completeDays(period.getPeriodFrom(), period.getPeriodTo(),
                        period.getReportGeneratedAt(), period.getImportedAt()))
                .toList();
        return new ImportCoverage(merge(sales), merge(documents));
    }

    /**
     * Dni, które raport objął w całości: najdalej do dnia przed wygenerowaniem. W dniu wydruku sklep jeszcze
     * sprzedaje i wystawia dokumenty, a raport dokumentów ma okres aż do jutra (23.12.2026 raport z 9:37 z okresem
     * do 24.12 ukrył popołudniowe dokumenty, bo kolejny powstał dopiero po świętach). Raport tylko z dnia wydruku
     * daje pusty okres, który {@link #merge} pomija.
     */
    public static DateRange completeDays(LocalDate from, LocalDate to, LocalDateTime generatedAt, Instant importedAt) {
        LocalDate generated = generatedAt != null ? generatedAt.toLocalDate()
                : importedAt.atZone(StoreTime.ZONE).toLocalDate();
        return new DateRange(from, to.isBefore(generated) ? to : generated.minusDays(1));
    }

    /** Okresy połączone w rozłączne, od najstarszego; stykające się dzień po dniu stają się jednym. */
    public static List<DateRange> merge(List<DateRange> ranges) {
        List<DateRange> sorted = ranges.stream()
                .filter(range -> !range.to().isBefore(range.from()))
                .sorted(Comparator.comparing(DateRange::from))
                .toList();
        List<DateRange> merged = new ArrayList<>();
        for (DateRange range : sorted) {
            DateRange last = merged.isEmpty() ? null : merged.getLast();
            if (last != null && !range.from().isAfter(last.to().plusDays(1))) {
                if (range.to().isAfter(last.to())) {
                    merged.set(merged.size() - 1, new DateRange(last.from(), range.to()));
                }
            } else {
                merged.add(range);
            }
        }
        return merged;
    }
}
