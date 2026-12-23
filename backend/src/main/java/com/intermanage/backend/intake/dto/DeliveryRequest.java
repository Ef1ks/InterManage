package com.intermanage.backend.intake.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.intermanage.backend.intake.entity.DeliveryCategory;
import com.intermanage.backend.intake.entity.DeliveryKind;
import com.intermanage.backend.intake.entity.DiscrepancyResolution;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Dostawa z telefonu. {@code id} nadaje telefon (ponowiona wysyłka z kolejki zwraca tę samą dostawę), zdjęcia są już
 * wysłane ({@code photoIds}). Dostawca z listy ({@code supplierId}) albo wpisany ({@code supplierName}, {@code supplierNip}).
 */
public record DeliveryRequest(
        @NotNull(message = "Brak identyfikatora dostawy") UUID id,
        @NotNull(message = "Wybierz rodzaj dostawy") DeliveryKind kind,
        /** Pusta (starsza aplikacja) = zwykła dostawa. */
        DeliveryCategory category,
        UUID supplierId,
        @Size(max = 200, message = "Maksymalnie 200 znaków") String supplierName,
        @Size(max = 20, message = "Nieprawidłowy NIP") String supplierNip,
        /** Dostawca wskazany przez AI; pusty = nie. */
        Boolean supplierRecognized,
        @Size(max = 100, message = "Maksymalnie 100 znaków") String documentNumber,
        LocalDate documentDate,
        @Size(max = 2000, message = "Maksymalnie 2000 znaków") String description,
        /** Ilości zgodne z dokumentem; pusty = tak. */
        Boolean quantitiesMatch,
        @Size(max = 2000, message = "Maksymalnie 2000 znaków") String discrepancyNote,
        DiscrepancyResolution discrepancyResolution,
        @DecimalMin(value = "-40", message = "Temperatura od -40 do 30 °C")
        @DecimalMax(value = "30", message = "Temperatura od -40 do 30 °C") BigDecimal chilledTemperature,
        @DecimalMin(value = "-40", message = "Temperatura od -40 do 30 °C")
        @DecimalMax(value = "30", message = "Temperatura od -40 do 30 °C") BigDecimal frozenTemperature,
        @NotNull(message = "Dodaj zdjęcia dostawy")
        @Size(max = 20, message = "Najwyżej 20 zdjęć") List<UUID> photoIds,
        /** Obrót zdjęć z telefonu (id zdjęcia: stopnie w prawo); brak wpisu zostawia obrót z odczytu dokumentu. */
        Map<UUID, Integer> photoRotations) {
}
