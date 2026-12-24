package com.intermanage.backend.assistant.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

/**
 * Szybkie polecenie z kodem artykułu (EAN, kod wagi albo ITM8). {@code target}: artykuł, do którego dopiąć kod
 * ({@code LINK}, puste = szuka program). {@code price} i {@code to}: cena i ostatni dzień promocji. Pozostałe pola to
 * odpowiedzi na pytania z {@link AssistantQuickReply}: {@code weighed} (na wagę albo na sztuki), {@code pack}
 * (opakowanie kodu), {@code move} (przeniesienie kodu z innego artykułu), {@code unblock} (zdjęcie blokady),
 * {@code vatPercent} (stawka, 0 = osoba nie wie).
 */
public record AssistantQuickRequest(
        @NotNull(message = "Wybierz polecenie")
        AssistantQuickCommand command,
        @NotBlank(message = "Podaj kod EAN albo ITM8") @Size(max = 40, message = "Kod jest za długi")
        String code,
        @Size(max = 40, message = "Kod jest za długi")
        String target,
        @Positive(message = "Cena musi być większa od zera")
        @Digits(integer = 7, fraction = 2, message = "Cena może mieć najwyżej 2 miejsca po przecinku")
        BigDecimal price,
        LocalDate to,
        Boolean weighed,
        BigDecimal pack,
        Boolean move,
        Boolean unblock,
        Integer vatPercent,
        UUID conversationId) {
}
