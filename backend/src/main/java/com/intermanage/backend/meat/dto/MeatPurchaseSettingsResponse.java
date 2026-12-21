package com.intermanage.backend.meat.dto;

import java.util.List;
import java.util.UUID;

/**
 * Ustawienia zakupu mięsa sklepu.
 *
 * @param notifyConversationId rozmowa, na którą idzie informacja o przesłanym WZ; {@code null} = bez informacji
 * @param notifyConversationName jej nazwa ({@code null}, gdy nie ma jej wśród moich rozmów)
 * @param conversations          rozmowy do wyboru: czat tego sklepu i grupy, w których jestem (sklepu i niezależne)
 */
public record MeatPurchaseSettingsResponse(UUID notifyConversationId, String notifyConversationName,
        List<Conversation> conversations) {

    /** @param hint czat całego sklepu, grupa sklepu albo grupa niezależna, z liczbą osób */
    public record Conversation(UUID id, String name, String hint) {
    }
}
