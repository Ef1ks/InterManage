package com.intermanage.backend.auth.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/**
 * Układ ekranu zapisany dla konta (np. przyciski paska i szerokości kolumn Wprowadzania danych). Treść to JSON, którego
 * budowę zna front; {@code null} = układ domyślny. Wiersz nadpisywany, poprzedni układ przywraca toast „Przywróć”.
 */
@Entity
@Table(name = "user_layouts")
public class UserLayout {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "user_id", nullable = false, updatable = false)
    private AppUser user;

    @Column(name = "layout_key", nullable = false, updatable = false)
    private String layoutKey;

    @Column(name = "data")
    private String data;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    protected UserLayout() {
    }

    public UserLayout(AppUser user, String layoutKey) {
        this.user = user;
        this.layoutKey = layoutKey;
        this.updatedAt = Instant.now();
    }

    public void change(String data) {
        this.data = data;
        this.updatedAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public String getLayoutKey() {
        return layoutKey;
    }

    public String getData() {
        return data;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }
}
