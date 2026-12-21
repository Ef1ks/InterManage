package com.intermanage.backend.bakery.dto;

import java.util.UUID;

/** Artykuł dla pozycji skanu WZ; {@code productId == null} = pozycja bez artykułu. */
public record BakeryScanAssignRequest(UUID productId) {
}
