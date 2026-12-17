package com.intermanage.backend.produceorder.dto;

import java.util.UUID;

import jakarta.validation.constraints.NotBlank;

/** Przeniesienie nazwy artykułu do innego rodzaju; bez {@code kindId} = to nie warzywo ani owoc. */
public record ProduceNameMoveRequest(@NotBlank String nameKey, UUID kindId) {
}
