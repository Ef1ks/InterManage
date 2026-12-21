package com.intermanage.backend.meat.dto;

import java.util.UUID;

/** @param notifyConversationId rozmowa na informacje o przesłanych WZ; {@code null} = wyłączone */
public record MeatPurchaseSettingsRequest(UUID notifyConversationId) {
}
