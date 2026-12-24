package com.intermanage.backend.assistant.dto;

import java.util.List;
import java.util.Map;

/**
 * Wynik szybkiego polecenia: zapisana odpowiedź w rozmowie ({@code reply}) albo pytanie, bez którego nie da się go
 * wykonać ({@code question}); wtedy w rozmowie nic nie zostaje.
 */
public record AssistantQuickReply(AssistantReply reply, Question question) {

    /** Bez {@code options} osoba ma podać artykuł w polu {@code target}. */
    public record Question(String text, List<Option> options) {
    }

    /** Odpowiedź do kliknięcia: {@code answer} to pola {@link AssistantQuickRequest} do ponownego wysłania. */
    public record Option(String label, Map<String, Object> answer) {
    }
}
