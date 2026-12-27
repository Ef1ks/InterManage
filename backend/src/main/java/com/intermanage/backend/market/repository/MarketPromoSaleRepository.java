package com.intermanage.backend.market.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.market.entity.MarketPromoSale;

public interface MarketPromoSaleRepository extends JpaRepository<MarketPromoSale, UUID> {

    /** Promocje okresu na artykuł, od największej obniżki. */
    interface Total {
        String getEan();

        String getName();

        long getChanges();

        BigDecimal getQuantity();

        BigDecimal getAmount();
    }

    @Query("""
            select p.ean as ean, max(p.name) as name, sum(p.changes) as changes, sum(p.quantity) as quantity,
                   sum(p.value) as amount
            from MarketPromoSale p where p.storeId = :storeId and p.day between :from and :to
            group by p.ean order by sum(p.value)""")
    List<Total> findTotals(UUID storeId, LocalDate from, LocalDate to);

    /** Poprzedni odczyt tego samego dnia, zastępowany nowym. */
    @Modifying
    @Query("delete from MarketPromoSale r where r.storeId = :storeId and r.day = :day")
    void deleteDay(UUID storeId, LocalDate day);
}
