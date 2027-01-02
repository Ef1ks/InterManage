package com.intermanage.backend.layout.entity;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Wersja wyglądu obowiązująca w sklepie; {@code layoutId} puste = układ domyślny. */
@Entity
@Table(name = "store_page_layouts")
public class StorePageLayout {

    @Id
    @Column(name = "store_id")
    private UUID storeId;

    @Column(name = "layout_id")
    private UUID layoutId;

    protected StorePageLayout() {
    }

    public StorePageLayout(UUID storeId, UUID layoutId) {
        this.storeId = storeId;
        this.layoutId = layoutId;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getLayoutId() {
        return layoutId;
    }

    public void setLayoutId(UUID layoutId) {
        this.layoutId = layoutId;
    }
}
