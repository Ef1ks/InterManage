package com.intermanage.backend.market.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.market.entity.MarketHour;

public interface MarketHourRepository extends JpaRepository<MarketHour, UUID> {

    List<MarketHour> findByStoreIdAndDayOrderByHour(UUID storeId, LocalDate day);

    /** Poprzedni odczyt tego samego dnia, zastępowany nowym. */
    @Modifying
    @Query("delete from MarketHour r where r.storeId = :storeId and r.day = :day")
    void deleteDay(UUID storeId, LocalDate day);
}
