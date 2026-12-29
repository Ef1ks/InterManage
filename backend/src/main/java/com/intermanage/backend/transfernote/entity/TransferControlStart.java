package com.intermanage.backend.transfernote.entity;

import java.time.LocalDate;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Dzień, od którego MM trzeba przeliczyć (jeden wiersz z V336). */
@Entity
@Table(name = "transfer_control_start")
public class TransferControlStart {

    @Id
    @Column(name = "started_on")
    private LocalDate startedOn;

    protected TransferControlStart() {
    }

    public LocalDate getStartedOn() {
        return startedOn;
    }
}
