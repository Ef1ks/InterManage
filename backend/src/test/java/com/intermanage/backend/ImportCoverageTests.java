package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.importguide.dto.ImportCoverage.DateRange;
import com.intermanage.backend.importguide.service.ImportCoverageService;

class ImportCoverageTests {

    private static DateRange range(String from, String to) {
        return new DateRange(LocalDate.parse(from), LocalDate.parse(to));
    }

    @Test
    void mergesOverlappingAndTouchingPeriodsAndKeepsGaps() {
        List<DateRange> merged = ImportCoverageService.merge(List.of(
                range("2026-10-01", "2026-11-17"),
                range("2024-01-01", "2024-06-30"),
                range("2024-07-01", "2024-08-15"),
                range("2024-08-01", "2024-08-10"),
                range("2026-11-10", "2026-11-09")));

        assertThat(merged).containsExactly(range("2024-01-01", "2024-08-15"), range("2026-10-01", "2026-11-17"));
    }

    /** 10023: raport z 23.12.2026 9:37 (okres do 24.12) i następny z 27.12 (od 25.12); 23 i 24.12 trzeba dobrać. */
    @Test
    void dayOfPrintingIsNotCoveredYet() {
        List<DateRange> covered = ImportCoverageService.merge(List.of(
                ImportCoverageService.completeDays(LocalDate.parse("2026-12-01"), LocalDate.parse("2026-12-24"),
                        LocalDateTime.parse("2026-12-23T09:37:45"), Instant.parse("2026-12-23T08:37:57Z")),
                ImportCoverageService.completeDays(LocalDate.parse("2026-12-25"), LocalDate.parse("2026-12-28"),
                        LocalDateTime.parse("2026-12-27T06:52:33"), Instant.parse("2026-12-27T05:53:16Z")),
                // Bez daty wygenerowania liczy się dzień wgrania; raport tylko z dnia wydruku nie obejmuje niczego.
                ImportCoverageService.completeDays(LocalDate.parse("2026-12-30"), LocalDate.parse("2026-12-31"),
                        null, Instant.parse("2026-12-30T06:00:00Z"))));

        assertThat(covered).containsExactly(range("2026-12-01", "2026-12-22"), range("2026-12-25", "2026-12-26"));
    }

    @Test
    void finishedPeriodIsCoveredWhole() {
        assertThat(ImportCoverageService.completeDays(LocalDate.parse("2026-12-19"), LocalDate.parse("2026-12-30"),
                LocalDateTime.parse("2026-12-31T06:10:15"), Instant.parse("2026-12-31T05:10:25Z")))
                .isEqualTo(range("2026-12-19", "2026-12-30"));
    }
}
