package com.intermanage.backend.product.entity;

import java.io.Serializable;
import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Embeddable;
import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Table;

/** Wynik szukania zdjęcia kodu w jednym zapasowym źródle; {@code url} pusty = źródło go nie ma. */
@Entity
@Table(name = "external_product_photos")
public class ExternalProductPhoto {

    @Embeddable
    public record Key(@Column(length = 14) String code,
            @Enumerated(EnumType.STRING) @Column(length = 20) ExternalPhotoSource source) implements Serializable {
    }

    @EmbeddedId
    private Key id;

    @Column(length = 500)
    private String url;

    @Column(name = "thumbnail_url", length = 500)
    private String thumbnailUrl;

    @Column(name = "checked_at", nullable = false)
    private Instant checkedAt;

    protected ExternalProductPhoto() {
    }

    public ExternalProductPhoto(String code, ExternalPhotoSource source, String url, String thumbnailUrl,
            Instant checkedAt) {
        this.id = new Key(code, source);
        this.url = url;
        this.thumbnailUrl = thumbnailUrl;
        this.checkedAt = checkedAt;
    }

    public String getCode() {
        return id.code();
    }

    public ExternalPhotoSource getSource() {
        return id.source();
    }

    public String getUrl() {
        return url;
    }

    public String getThumbnailUrl() {
        return thumbnailUrl;
    }
}
