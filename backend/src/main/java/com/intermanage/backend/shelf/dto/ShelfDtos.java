package com.intermanage.backend.shelf.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.shelf.component.ExpiryScoring;
import com.intermanage.backend.shelf.entity.BatchSource;
import com.intermanage.backend.shelf.entity.BatchStatus;
import com.intermanage.backend.shelf.entity.MapElementKind;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** Żądania i odpowiedzi modułu mapy sklepu i dat ważności. */
public final class ShelfDtos {

    private ShelfDtos() {
    }

    // --- Włączenie modułu ---

    public record Feature(boolean enabled, Instant enabledAt) {
    }

    public record FeatureRequest(boolean enabled) {
    }

    // --- Mapa ---

    public record ElementRequest(@NotNull UUID id, @NotNull MapElementKind kind,
            @NotBlank @Size(max = 60) String name, int x, int y,
            @Min(10) @Max(100000) int length, @Min(10) @Max(100000) int width,
            @Min(0) @Max(359) int rotation, @Min(0) @Max(30) int shelfCount,
            @Pattern(regexp = "#[0-9a-fA-F]{6}") String color, UUID aisleId, UUID segmentId, int routeOrder) {
    }

    public record SegmentDto(@NotNull UUID id, @NotNull UUID aisleId, @NotBlank @Size(max = 60) String name,
            int position) {
    }

    public record MapRequest(@NotNull @Size(max = 2000) List<@Valid ElementRequest> elements,
            @NotNull @Size(max = 500) List<@Valid SegmentDto> segments) {
    }

    /** Półka na mapie: produkty i najgorszy alert partii jej produktów. */
    public record ShelfSummary(UUID id, String code, int position, int productCount, int alertCount,
            ExpiryScoring.Risk worstRisk) {
    }

    public record ElementResponse(UUID id, MapElementKind kind, String name, String code, int x, int y, int length,
            int width, int rotation, int shelfCount, String color, UUID aisleId, UUID segmentId, int routeOrder,
            List<ShelfSummary> shelves) {
    }

    /** {@code removedAt}: chwila usunięcia elementów tym zapisem (do „Przywróć”), bez usunięć {@code null}. */
    public record MapResponse(List<ElementResponse> elements, List<SegmentDto> segments, Instant removedAt) {
    }

    public record RestoreMapRequest(@NotNull Instant at) {
    }

    // --- Produkty na półkach ---

    /**
     * Produkt na półce; {@code risk}: najgorszy alert jego partii w oknie alertu (krótki termin), bez alertu
     * {@code null}.
     */
    public record ShelfItem(UUID id, UUID shelfId, String itm8, String ean, String name, String brand,
            String subfamilyCode, String subfamilyName, BigDecimal stock, long openBatches, LocalDate nearestExpiry,
            ExpiryScoring.Risk risk) {
    }

    public record ShelfProducts(UUID shelfId, UUID elementId, String elementName, int position, List<ShelfItem> items) {
    }

    public record NomenclaturesRequest(@NotEmpty @Size(max = 50) List<@Pattern(regexp = "\\d{2}|\\d{4}|\\d{6}") String> codes) {
    }

    public record AddProductRequest(@NotBlank @Pattern(regexp = "\\d{1,13}") String itm8) {
    }

    /** Kilka artykułów naraz (wyszukiwarka półki, sprawdzenie, gdzie już stoją). */
    public record Itm8sRequest(@NotEmpty @Size(max = 2000) List<@NotBlank @Pattern(regexp = "\\d{1,13}") String> itm8s) {
    }

    /** Artykuł stojący na półce: wpis (do przeniesienia) i miejsce. */
    public record Placement(UUID productId, String itm8, Location location) {
    }

    public record IdsRequest(@NotEmpty @Size(max = 5000) List<UUID> ids) {
    }

    public record MoveRequest(@NotEmpty @Size(max = 5000) List<UUID> ids, @NotNull UUID shelfId) {
    }

    /** Zamiana miejscami dwóch regałów / palet albo zawartości dwóch półek. */
    public record SwapRequest(@NotNull UUID first, @NotNull UUID second) {
    }

    /** Wynik zamiany półek: ile produktów przeszło w każdą stronę (te same artykuły na obu zostają). */
    public record ShelfSwap(int toSecond, int toFirst) {
    }

    /** Zmienione wpisy produktów na półkach (do cofnięcia). */
    public record ProductsChange(List<UUID> ids, int skipped) {
    }

    /** Miejsce na mapie: „Alejka 3 · Regał B · półka 2”. */
    public record Location(UUID shelfId, UUID elementId, UUID aisleId, UUID segmentId, String label) {
    }

    // --- Partie ---

    public record BatchItem(UUID id, String itm8, String ean, String name, String brand, String subfamilyCode,
            BigDecimal stock, LocalDate expiryDate, long daysLeft, BigDecimal initialQty, BigDecimal currentQty,
            BigDecimal legacyQty, BatchStatus status, BatchSource source, boolean confirmed, LocalDate salesFrom,
            BigDecimal sold, BigDecimal score, ExpiryScoring.Risk risk, boolean inAlert, boolean expired,
            int alertDays, Location location, Instant createdAt) {
    }

    public record BatchList(LocalDate today, LocalDate lastSaleDate, List<BatchItem> items) {
    }

    public record NewBatchRequest(@NotBlank @Pattern(regexp = "\\d{1,13}") String itm8, @NotNull LocalDate expiryDate,
            @NotNull @DecimalMin("0") @DecimalMax("999999") BigDecimal quantity,
            @DecimalMin("0") @DecimalMax("999999") BigDecimal legacyQty) {
    }

    /** Przed wyłożeniem: najstarsza partia na półce i czy pytać o stare sztuki. */
    public record BatchCheck(String itm8, String name, LocalDate oldestExpiry, boolean askLegacy, int alertDays,
            List<BatchItem> open) {
    }

    public record CreatedBatch(BatchItem batch, boolean shorterThanShelf, LocalDate oldestExpiry) {
    }

    public enum BatchAction {
        DEPLETED,
        DISCOUNTED,
        WRITTEN_OFF,
        ADJUST,
        CONFIRM
    }

    public record BatchActionRequest(@NotNull BatchAction action,
            @DecimalMin("0") @DecimalMax("999999") BigDecimal quantity, LocalDate expiryDate,
            @Size(max = 200) String note) {
    }

    public record Movement(UUID id, BigDecimal deltaQty, String reason, String statusBefore, String statusAfter,
            String note, String userName, String collectorName, UUID revertedId, Instant createdAt) {
    }

    // --- Dni alertu ---

    public record AlertRuleResponse(UUID id, String code, String itm8, String name, int alertDays,
            boolean askLegacy) {
    }

    public record AlertRules(int defaultDays, List<AlertRuleResponse> rules) {
    }

    public record AlertRuleRequest(@Pattern(regexp = "\\d{2}|\\d{4}|\\d{6}") String code,
            @Pattern(regexp = "\\d{1,13}") String itm8, @Min(0) @Max(365) int alertDays, boolean askLegacy) {
    }

    public record DefaultDaysRequest(@Min(0) @Max(365) int days) {
    }

    // --- Obchody ---

    public record RoundPartRequest(@NotNull UUID aisleId, UUID segmentId) {
    }

    public record RoundRequest(@NotNull UUID collectorId,
            @NotEmpty @Size(max = 50) List<@Valid RoundPartRequest> parts) {
    }

    public record RoundResponse(UUID id, UUID collectorId, String collectorName, String name, List<String> parts,
            Instant createdAt, String createdBy, Instant downloadedAt, Instant finishedAt, Instant cancelledAt) {
    }

    /** Pozycja listy obchodu z miejscem w obrębie wybranych alejek. */
    public record RoundLine(BatchItem batch, String location, int order, UUID shelfId) {
    }

    public record CollectorOption(UUID id, String name) {
    }
}
