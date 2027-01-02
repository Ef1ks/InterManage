package com.intermanage.backend.auth.dto;

import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionGroup;

/**
 * Moduł w tabeli uprawnień. {@code manageable}: ma Zarządzanie, inaczej tylko Brak i Użytkowanie; {@code pending}: nowy,
 * właściciel jeszcze nie ustawił, kto go ma.
 */
public record PermissionCategoryResponse(PermissionCategory code, String label, String description,
        PermissionGroup group, String groupLabel, boolean manageable, boolean pending) {
}
