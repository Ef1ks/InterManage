package com.intermanage.backend.auth.dto;

import java.util.Map;

import jakarta.validation.constraints.NotNull;

import com.intermanage.backend.auth.entity.PermissionLevel;

/** Poziom nowego modułu dla rang (klucz rangi → poziom) we wszystkich sklepach; puste = tylko Aderon. */
public record PermissionModuleReviewRequest(
        @NotNull(message = "Podaj uprawnienia rang") Map<String, PermissionLevel> levels) {
}
