package com.intermanage.backend.product.controller;

import java.time.Duration;
import java.util.UUID;

import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.product.entity.OwnProductPhoto;
import com.intermanage.backend.product.service.OwnPhotoService;

/** Własne zdjęcie produktu zapisane w bazie (serwer bez R2), dla każdego zalogowanego. */
@RestController
@RequestMapping("/api/product-photos")
public class OwnPhotoFileController {

    private final OwnPhotoService photos;

    public OwnPhotoFileController(OwnPhotoService photos) {
        this.photos = photos;
    }

    @GetMapping("/{id}")
    public ResponseEntity<byte[]> file(@PathVariable UUID id) {
        OwnProductPhoto photo = photos.file(id);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePrivate().immutable())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(photo.getContentType()))
                .body(photo.getContent());
    }
}
