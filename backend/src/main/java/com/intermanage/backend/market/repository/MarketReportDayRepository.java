package com.intermanage.backend.market.repository;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.market.entity.MarketReportDay;
import com.intermanage.backend.market.entity.MarketReport;

public interface MarketReportDayRepository extends JpaRepository<MarketReportDay, UUID> {

    Optional<MarketReportDay> findByStoreIdAndReportAndDay(UUID storeId, MarketReport report, LocalDate day);

    List<MarketReportDay> findByStoreIdAndDayBetween(UUID storeId, LocalDate from, LocalDate to);

    List<MarketReportDay> findByStoreIdAndReportAndDayBetween(UUID storeId, MarketReport report, LocalDate from,
            LocalDate to);

    List<MarketReportDay> findByJobId(UUID jobId);

    /** Dni do pobrania, od najnowszego; dzisiejszy pobiera makro godzinowe. */
    @Query("""
            select d from MarketReportDay d
            where d.storeId = :storeId and not d.complete and d.jobId is null and d.day < :today
                and d.attempts < :maxAttempts
            order by d.day desc, d.report""")
    List<MarketReportDay> findWaiting(UUID storeId, LocalDate today, int maxAttempts);

    @Query("select distinct d.jobId from MarketReportDay d where d.storeId = :storeId and d.jobId is not null")
    List<UUID> findTakenJobIds(UUID storeId);

    interface Summary {
        LocalDate getFirstDay();

        LocalDate getLastDay();

        Instant getLastImportedAt();

        long getWaiting();
    }

    @Query("""
            select min(case when d.importedAt is not null then d.day end) as firstDay,
                   max(case when d.importedAt is not null then d.day end) as lastDay,
                   max(d.importedAt) as lastImportedAt,
                   count(case when not d.complete and d.day < :today and d.attempts < :maxAttempts then 1 end) as waiting
            from MarketReportDay d where d.storeId = :storeId and d.report = :report""")
    Summary summary(UUID storeId, MarketReport report, LocalDate today, int maxAttempts);

    /** Dni, których nie udało się pobrać mimo prób, od najnowszego. */
    @Query("""
            select d from MarketReportDay d
            where d.storeId = :storeId and d.report = :report and not d.complete and d.day < :today
                and d.attempts >= :maxAttempts
            order by d.day desc""")
    List<MarketReportDay> findFailed(UUID storeId, MarketReport report, LocalDate today, int maxAttempts);
}
