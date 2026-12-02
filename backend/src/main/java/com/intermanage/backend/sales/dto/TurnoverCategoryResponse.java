package com.intermanage.backend.sales.dto;

import java.util.List;
import java.util.UUID;

/** Kategoria pliku obrotów z dostawcami. */
public record TurnoverCategoryResponse(UUID id, String name, List<String> nomenclatureCodes) {
}
