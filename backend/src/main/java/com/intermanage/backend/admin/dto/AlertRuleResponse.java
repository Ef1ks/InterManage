package com.intermanage.backend.admin.dto;

import com.intermanage.backend.admin.entity.AlertRule;
import com.intermanage.backend.admin.entity.AlertSeverity;

/** Reguła wykrywania do listy „Co sprawdzam”. */
public record AlertRuleResponse(AlertRule rule, String label, String description, AlertSeverity severity) {
}
