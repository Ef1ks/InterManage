package com.intermanage.backend.sales.entity;

import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Wiersz listy zadań: zakup dostawcy (NIP) w rejonie należy do zadania pod jego numerem w portalu. */
@Entity
@Table(name = "supplier_tasks")
public class SupplierTask {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "list_id", nullable = false, updatable = false)
    private SupplierTaskList list;

    @Column(nullable = false, updatable = false)
    private int position;

    @Column(name = "region_code", nullable = false, length = 2, updatable = false)
    private String regionCode;

    @Column(name = "task_name", nullable = false, length = 200, updatable = false)
    private String taskName;

    /** Numer dostawcy w portalu, np. {@code D0000126}. */
    @Column(name = "supplier_number", nullable = false, length = 20, updatable = false)
    private String supplierNumber;

    @Column(name = "supplier_name", nullable = false, length = 200, updatable = false)
    private String supplierName;

    @Column(nullable = false, length = 10, updatable = false)
    private String nip;

    protected SupplierTask() {
    }

    public SupplierTask(SupplierTaskList list, int position, String regionCode, String taskName, String supplierNumber,
            String supplierName, String nip) {
        this.list = list;
        this.position = position;
        this.regionCode = regionCode;
        this.taskName = taskName;
        this.supplierNumber = supplierNumber;
        this.supplierName = supplierName;
        this.nip = nip;
    }

    public String getRegionCode() {
        return regionCode;
    }

    public String getTaskName() {
        return taskName;
    }

    public String getSupplierNumber() {
        return supplierNumber;
    }

    public String getSupplierName() {
        return supplierName;
    }

    public String getNip() {
        return nip;
    }
}
