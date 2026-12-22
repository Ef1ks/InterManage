package com.intermanage.backend.portal.dto;

import java.time.Instant;
import java.util.List;

/**
 * Stan pobierania z portalu w sklepie: czy jest logowanie (bez hasła), czy któryś agent sklepu już to umie
 * ({@code agentReady}: wersja od 1.20.0) i ostatnie sprawdzenia.
 * {@code sowaLogin} puste = bez konta SOWA; {@code sowaAgentReady}: agent umie się do niej zalogować.
 */
public record PortalSettingsResponse(boolean configured, String login, boolean enabled, Instant updatedAt,
        String updatedBy, boolean agentReady, String minAgentVersion, String sowaLogin,
        boolean sowaAgentReady, String minSowaAgentVersion, List<PortalTaskResponse> tasks) {
}
