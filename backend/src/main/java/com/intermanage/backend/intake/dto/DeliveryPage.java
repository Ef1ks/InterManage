package com.intermanage.backend.intake.dto;

import java.util.List;

/**
 * Strona listy „Nowe dostawy” (po {@code DeliveryIntakeService.PAGE_SIZE}, kolejne przy przewijaniu), najnowsze
 * najpierw. {@code counts}: liczby dostaw w zakładkach przy tych samych filtrach.
 */
public record DeliveryPage(List<DeliveryResponse> deliveries, int page, boolean hasMore, Counts counts) {

    /** Dostawy w zakładkach: do potwierdzenia, do wprowadzenia, wprowadzone, kosztowe, gratisy, z bazy, anulowane. */
    public record Counts(long newCount, long open, long entered, long cost, long free, long base, long cancelled) {
    }
}
