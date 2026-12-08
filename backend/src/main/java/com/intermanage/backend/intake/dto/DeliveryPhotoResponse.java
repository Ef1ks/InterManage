package com.intermanage.backend.intake.dto;

import java.util.UUID;

/** Wysłane zdjęcie palety albo paczki; jego id idzie potem w {@code DeliveryRequest.photoIds}. */
public record DeliveryPhotoResponse(UUID photoId) {
}
