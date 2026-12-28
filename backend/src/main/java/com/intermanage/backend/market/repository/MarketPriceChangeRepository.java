package com.intermanage.backend.market.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.market.entity.MarketPriceChange;

public interface MarketPriceChangeRepository extends JpaRepository<MarketPriceChange, UUID> {

    List<MarketPriceChange> findByStoreIdAndDayBetweenOrderBySoldAt(UUID storeId, LocalDate from, LocalDate to);

    /** Poprzedni odczyt tego samego dnia, zastępowany nowym. */
    @Modifying
    @Query("delete from MarketPriceChange r where r.storeId = :storeId and r.day = :day")
    void deleteDay(UUID storeId, LocalDate day);
}
