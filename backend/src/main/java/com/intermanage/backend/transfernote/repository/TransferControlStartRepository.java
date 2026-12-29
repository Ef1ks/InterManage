package com.intermanage.backend.transfernote.repository;

import java.time.LocalDate;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.transfernote.entity.TransferControlStart;

public interface TransferControlStartRepository extends JpaRepository<TransferControlStart, LocalDate> {

    /** MM sprzed tego dnia są zaległe: nie trzeba ich liczyć ani o nich przypominać. */
    default LocalDate day() {
        return findAll().stream().map(TransferControlStart::getStartedOn).findFirst().orElse(LocalDate.EPOCH);
    }
}
