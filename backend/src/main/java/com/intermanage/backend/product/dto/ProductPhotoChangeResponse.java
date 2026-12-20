package com.intermanage.backend.product.dto;

import java.util.UUID;

/** Wynik zmiany własnego zdjęcia; {@code previousId}: poprzednie, do „Przywróć”. */
public record ProductPhotoChangeResponse(UUID id, UUID previousId) {
}
