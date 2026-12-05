package com.intermanage.backend.admin.dto;

import java.time.Instant;

/**
 * Zadanie w tle ({@code @Scheduled}). {@code lastStatus}: NONE (jeszcze nie ruszyło), STARTED (trwa), SUCCESS,
 * ERROR. Liczniki ({@code runs}, {@code failures}, czasy) liczą się od startu backendu.
 */
public record BackgroundJobResponse(String key, String module, String method, String className, String schedule,
        Instant nextRunAt, Instant lastRunAt, String lastStatus, String lastStatusError, long runs, long failures,
        Long lastDurationMs, Long maxDurationMs, Instant lastFailureAt, String lastError) {
}
