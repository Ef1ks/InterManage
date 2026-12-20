package com.intermanage.backend.product.dto;

import java.util.UUID;

import com.intermanage.backend.product.entity.ExternalPhotoSource;

/**
 * Zdjęcie produktu; adresy puste, gdy nikt go nie ma. {@code ownId}: zdjęcie dodane przez nas (można je usunąć),
 * {@code source}: zapasowe źródło, puste przy własnym i z portalu Grupy Muszkieterów.
 */
public record ProductPhotoResponse(String url, String thumbnailUrl, String ean, UUID ownId,
        ExternalPhotoSource source) {

    public static final ProductPhotoResponse NONE = new ProductPhotoResponse(null, null, null, null, null);
}
