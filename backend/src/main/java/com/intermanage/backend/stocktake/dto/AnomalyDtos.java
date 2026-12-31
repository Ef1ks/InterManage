package com.intermanage.backend.stocktake.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.stocktake.entity.AnomalyReportStatus;
import com.intermanage.backend.stocktake.entity.StocktakeAnomalyCheck;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Zakładka „Anomalie” wgranego wydruku ({@code stocktakes}) i trwającej inwentaryzacji ({@code store_inventories}). */
public final class AnomalyDtos {

    private AnomalyDtos() {
    }

    /** Dlaczego działu nie da się teraz sprawdzić. */
    public enum Blocked {
        /** Mięso, drób, garmaż: stany z nierozliczonej produkcji. */
        PRODUCTION,
        /** Policzono mniej niż 80% artykułów działu. */
        NOT_COUNTED,
        /** Stany inwentaryzacji nie są jeszcze zatrzymane. */
        NOT_FROZEN
    }

    /** {@code suggestedDate}: poprzednia inwentaryzacja znana programowi, do podpowiedzi. */
    public record Overview(boolean available, LocalDate day, LocalDate previousDate, LocalDate suggestedDate,
            List<Scope> scopes) {
    }

    /**
     * Dział do sprawdzenia: rejon albo rejony jednego wydruku ({@code regions} "20,21"). {@code counted} i {@code total}
     * tylko w trwającej inwentaryzacji: artykuły ze stanem innym niż 0.
     */
    public record Scope(String regions, String name, int articleCount, BigDecimal value, Integer counted,
            Integer total, Blocked blocked, Latest report) {
    }

    /** Ostatni raport działu. {@code outdated}: różnice albo data zmieniły się od jego powstania. */
    public record Latest(UUID id, AnomalyReportStatus status, String error, Instant createdAt, String createdBy,
            Instant finishedAt, LocalDate previousDate, boolean outdated) {
    }

    public record Check(String key, String checkedBy, Instant checkedAt) {
    }

    /** {@code content} puste, dopóki raport się liczy albo gdy się nie udał. */
    public record Details(UUID id, String regions, AnomalyReportStatus status, String error, AnomalyReport content,
            List<Check> checks) {
    }

    public record StartRequest(
            @NotNull(message = "Wybierz dział")
            @Pattern(regexp = "\\d{2}(,\\d{2}){0,9}", message = "Wybierz dział z listy") String regions) {
    }

    public record DateRequest(@NotNull(message = "Podaj dzień poprzedniej inwentaryzacji") LocalDate previousDate) {
    }

    public record CheckRequest(
            @NotBlank(message = "Wybierz pozycję raportu")
            @Size(max = StocktakeAnomalyCheck.KEY_LENGTH, message = "Nieznana pozycja raportu") String key,
            boolean checked) {
    }
}
