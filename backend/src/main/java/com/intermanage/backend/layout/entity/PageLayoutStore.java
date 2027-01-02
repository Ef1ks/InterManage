package com.intermanage.backend.layout.entity;

import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.store.entity.Store;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Sklep objęty zapisem wyglądu i wersja, którą miał przed nim ({@code null} = układ domyślny). */
@Entity
@Table(name = "page_layout_stores")
public class PageLayoutStore {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "layout_id", nullable = false, updatable = false)
    private PageLayout layout;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false, updatable = false)
    private Store store;

    @Column(name = "previous_layout_id", updatable = false)
    private UUID previousLayoutId;

    protected PageLayoutStore() {
    }

    public PageLayoutStore(PageLayout layout, Store store, UUID previousLayoutId) {
        this.layout = layout;
        this.store = store;
        this.previousLayoutId = previousLayoutId;
    }

    public PageLayout getLayout() {
        return layout;
    }

    public Store getStore() {
        return store;
    }

    public UUID getPreviousLayoutId() {
        return previousLayoutId;
    }
}
