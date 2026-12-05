package com.intermanage.backend.admin.dto;

import java.time.Instant;
import java.util.UUID;

import com.intermanage.backend.admin.entity.AlertRule;
import com.intermanage.backend.admin.entity.AlertSeverity;

/** Alert w panelu. {@code occurrences}: ile sprawdzeń (co minutę) go wykryło. */
public record AdminAlertResponse(UUID id, AlertRule rule, String ruleLabel, AlertSeverity severity, String subject,
        String title, String detail, String link, Instant firstSeenAt, Instant lastSeenAt, int occurrences,
        Instant notifiedAt, Instant resolvedAt, String resolvedByName) {
}
