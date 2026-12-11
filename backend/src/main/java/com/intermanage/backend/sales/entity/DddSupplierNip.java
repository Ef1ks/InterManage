package com.intermanage.backend.sales.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Dostawca DDD sklepu z szablonu pliku obrotów (opis w V260__ddd_supplier_nips.sql); zapis zapytaniem upsert. */
@Entity
@Table(name = "ddd_supplier_nips")
public class DddSupplierNip {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(nullable = false, updatable = false)
    private String nip;

    @Column(nullable = false)
    private String name;

    @Column(nullable = false)
    private LocalDate month;

    @Column(name = "seen_at", nullable = false)
    private Instant seenAt;

    protected DddSupplierNip() {
    }

    public String getNip() {
        return nip;
    }

    public LocalDate getMonth() {
        return month;
    }
}
