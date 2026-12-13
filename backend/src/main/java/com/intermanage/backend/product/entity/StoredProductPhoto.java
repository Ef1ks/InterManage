package com.intermanage.backend.product.entity;

import java.time.Instant;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Zapisany wynik sprawdzenia zdjęcia produktu na portalu; {@code url} pusty = zdjęcia nie było. */
@Entity
@Table(name = "product_photos")
public class StoredProductPhoto {

    @Id
    @Column(length = 14)
    private String code;

    @Column(length = 500)
    private String url;

    @Column(name = "thumbnail_url", length = 500)
    private String thumbnailUrl;

    @Column(name = "checked_at", nullable = false)
    private Instant checkedAt;

    protected StoredProductPhoto() {
    }

    public StoredProductPhoto(String code) {
        this.code = code;
    }

    public void update(String url, String thumbnailUrl, Instant checkedAt) {
        this.url = url;
        this.thumbnailUrl = thumbnailUrl;
        this.checkedAt = checkedAt;
    }

    public String getCode() {
        return code;
    }

    public String getUrl() {
        return url;
    }

    public String getThumbnailUrl() {
        return thumbnailUrl;
    }

    public Instant getCheckedAt() {
        return checkedAt;
    }
}
