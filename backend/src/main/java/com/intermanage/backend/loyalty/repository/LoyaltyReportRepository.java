package com.intermanage.backend.loyalty.repository;

import java.time.LocalDate;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.loyalty.entity.LoyaltyReport;

public interface LoyaltyReportRepository extends JpaRepository<LoyaltyReport, UUID> {

    Optional<LoyaltyReport> findByStoreIdAndPeriodFromAndPeriodToAndReplacedAtIsNull(UUID storeId, LocalDate from,
            LocalDate to);

    /** Koniec najnowszego okresu wierności sklepu (od niego liczymy, kiedy szukać następnego raportu). */
    @Query("select max(r.periodTo) from LoyaltyReport r where r.store.id = :storeId and r.replacedAt is null")
    Optional<LocalDate> findLastPeriodTo(UUID storeId);
}
