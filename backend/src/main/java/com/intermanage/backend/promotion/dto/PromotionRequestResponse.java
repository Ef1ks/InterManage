package com.intermanage.backend.promotion.dto;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Zlecenie promocji z asystenta. {@code status}: {@code WAITING} (makro w kolejce), {@code RUNNING}, {@code DONE},
 * {@code FAILED} (powód w {@code failure}), {@code CANCELLED}. {@code itemCount}: artykuły zlecenia, {@code stepsDone}
 * i {@code stepsTotal}: kroki ostatniego makra (artykuły), {@code resumable}: „Ponów” ruszy od artykułu, na którym
 * makro stanęło.
 */
public record PromotionRequestResponse(UUID id, LocalDate startDate, String status, String failure, int itemCount,
        Integer stepsDone, Integer stepsTotal, boolean resumable, String computer, Integer queuePosition) {
}
