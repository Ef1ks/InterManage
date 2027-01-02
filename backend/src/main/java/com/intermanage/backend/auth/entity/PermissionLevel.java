package com.intermanage.backend.auth.entity;

/**
 * Poziom dostępu do modułu: VIEW to w aplikacji „Użytkowanie”, EDIT „Zarządzanie”. Brak wpisu w randze oznacza brak
 * dostępu. EDIT obejmuje VIEW.
 */
public enum PermissionLevel {

    VIEW,
    EDIT;

    public boolean includes(PermissionLevel other) {
        return this.ordinal() >= other.ordinal();
    }

    public PermissionLevel higher(PermissionLevel other) {
        return includes(other) ? this : other;
    }

    public PermissionLevel atMost(PermissionLevel limit) {
        return includes(limit) ? limit : this;
    }

    /** Nazwa uprawnienia Spring Security, np. {@code SALES:VIEW}. */
    public static String authority(PermissionCategory category, PermissionLevel level) {
        return category.name() + ":" + level.name();
    }
}
