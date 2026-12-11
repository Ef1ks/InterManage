package com.intermanage.backend.produce.dto;

import java.util.UUID;

/**
 * Wynik „Zmień ceny”: ile cen poszło plikiem zmiany cen (z cenówkami), ile makrem ceny zwykłej (artykuły w promocji)
 * i zlecone makro ({@code macroJobId}); {@code macroError}: makra nie dało się zlecić (ceny zapisane, do zrobienia ręcznie).
 */
public record ProducePriceResult(int changed, int byFile, String fileName, int byMacro, UUID macroJobId,
        String macroError) {
}
