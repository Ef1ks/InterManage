package com.intermanage.backend.sales.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.sales.entity.TodaySales;

public interface TodaySalesRepository extends JpaRepository<TodaySales, UUID> {

    /** Poprzedni odczyt, zastępowany nowym. */
    @Modifying
    @Query(value = "delete from sales_today_lines where store_id = :storeId", nativeQuery = true)
    void deleteLines(UUID storeId);

    @Modifying
    @Query(value = """
            insert into sales_today_lines (store_id, itm8, quantity, cost_value, sale_value_gross, margin_value)
            select :storeId, r.itm8, r.quantity, r.cost_value, r.sale_value_gross, r.margin_value
            from unnest(cast(:itm8s as varchar[]), cast(:quantities as numeric[]), cast(:costs as numeric[]),
                        cast(:gross as numeric[]), cast(:margins as numeric[]))
                 as r(itm8, quantity, cost_value, sale_value_gross, margin_value)
            """, nativeQuery = true)
    void insertLines(UUID storeId, String[] itm8s, BigDecimal[] quantities, BigDecimal[] costs, BigDecimal[] gross,
            BigDecimal[] margins);

    interface SubfamilySales {
        /** Pusty = bez nomenklatury. */
        String getCode();

        BigDecimal getQuantity();

        BigDecimal getGross();

        BigDecimal getMargin();

        BigDecimal getPreviousGross();
    }

    /** Podrodziny z dzisiejszą sprzedażą albo ze sprzedażą całego dnia {@code previousDay}, bez rejonów 90 i 91. */
    @Query(value = """
            with today as (
                select coalesce(p.subfamily_code, '') as code, sum(l.quantity) as quantity,
                       sum(l.sale_value_gross) as gross, sum(l.margin_value) as margin
                from sales_today_lines l
                left join products p on p.store_id = l.store_id and p.itm8 = l.itm8
                where l.store_id = :storeId and """ + SaleRepository.COUNTED + """
                group by 1
            ), earlier as (
                select coalesce(p.subfamily_code, '') as code, sum(s.sale_value_gross) as gross
                from sales s
                left join products p on p.store_id = s.store_id and p.itm8 = s.itm8
                where s.store_id = :storeId and s.sale_date = :previousDay and """ + SaleRepository.COUNTED + """
                group by 1
            )
            select coalesce(t.code, e.code) as code, coalesce(t.quantity, 0) as quantity, coalesce(t.gross, 0) as gross,
                   coalesce(t.margin, 0) as margin, coalesce(e.gross, 0) as previous_gross
            from today t
            full join earlier e on e.code = t.code
            order by 1
            """, nativeQuery = true)
    List<SubfamilySales> sumBySubfamily(UUID storeId, LocalDate previousDay);

    interface ArticleSales {
        String getItm8();

        String getEan();

        String getName();

        BigDecimal getQuantity();

        BigDecimal getGross();

        BigDecimal getMargin();

        BigDecimal getPreviousGross();
    }

    /** Artykuły podrodziny sprzedane dziś ({@code code} pusty = bez nomenklatury), od największej sprzedaży. */
    @Query(value = """
            select l.itm8 as itm8, p.ean as ean, p.name as name, l.quantity as quantity, l.sale_value_gross as gross,
                   l.margin_value as margin,
                   coalesce((select sum(s.sale_value_gross) from sales s
                             where s.store_id = l.store_id and s.sale_date = :previousDay and s.itm8 = l.itm8), 0)
                       as previous_gross
            from sales_today_lines l
            left join products p on p.store_id = l.store_id and p.itm8 = l.itm8
            where l.store_id = :storeId and coalesce(p.subfamily_code, '') = :code
            order by l.sale_value_gross desc, l.itm8
            """, nativeQuery = true)
    List<ArticleSales> findArticles(UUID storeId, String code, LocalDate previousDay);
}
