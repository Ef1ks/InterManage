package com.intermanage.backend.product.dto;

/** Zdjęcie produktu z portalu Grupy Muszkieterów; oba pola puste, gdy portal go nie ma. */
public record ProductPhotoResponse(String url, String thumbnailUrl, String ean) {
}
