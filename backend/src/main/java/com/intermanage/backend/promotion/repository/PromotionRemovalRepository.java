package com.intermanage.backend.promotion.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.promotion.entity.PromotionRemoval;

public interface PromotionRemovalRepository extends JpaRepository<PromotionRemoval, UUID> {

    interface EndingRow {
        String getItm8();

        String getEan();

        String getName();

        String getBrand();

        BigDecimal getStock();

        String getRegionCode();

        String getRegionName();

        LocalDate getStartDate();

        LocalDate getEndDate();

        BigDecimal getPromoPrice();

        BigDecimal getRegularPrice();

        String getSource();

        LocalDate getNextFrom();

        LocalDate getNextTo();

        BigDecimal getNextPrice();

        UUID getRemovalId();

        Instant getRemovedAt();

        String getRemovedBy();
    }

    /**
     * Promocje kończące się w okresie: z listy promocji (rzeczywisty koniec, {@code effective_end}) i z plików kasy
     * (promocje założone ręcznie są tylko tam), jedna na artykuł i dzień końca, lista przed kasą. Artykuł, którego
     * promocja trwa dalej w tej samej cenie (przedłużona albo kolejna od następnego dnia), nie wchodzi, bo oznaczenia
     * zostają; kolejna promocja w innej cenie wchodzi z jej danymi (trzeba wymienić cenówkę).
     */
    @Query(value = """
            with ends as (
                select pr.itm8, pr.start_date, pr.effective_end as end_date, pr.promo_price,
                       pr.regular_sale_price as regular_price, pr.name as promo_name, 'LIST' as source, 0 as rank
                from promotions pr
                where pr.store_id = :storeId and pr.effective_end between :dateFrom and :dateTo
                  and pr.effective_end >= pr.start_date
                union all
                select t.itm8, t.promo_from, t.promo_to, t.promo_price, t.regular_price, null, 'TILL', 1
                from till_promotions t
                where t.store_id = :storeId and t.promo_to between :dateFrom and :dateTo and t.promo_to >= t.promo_from
            ), ending as (
                select distinct on (e.itm8, e.end_date) e.*
                from ends e
                order by e.itm8, e.end_date, e.rank, e.start_date desc
            ), periods as (
                select pr.itm8, pr.start_date, pr.effective_end as end_date, pr.promo_price
                from promotions pr
                where pr.store_id = :storeId and pr.effective_end > :dateFrom and pr.effective_end >= pr.start_date
                union all
                select t.itm8, t.promo_from, t.promo_to, t.promo_price
                from till_promotions t
                where t.store_id = :storeId and t.promo_to > :dateFrom
            )
            select e.itm8 as itm8, p.ean as ean, coalesce(p.name, e.promo_name) as name, p.brand as brand,
                   p.stock as stock, p.region_code as regionCode, nm.name as regionName,
                   e.start_date as startDate, e.end_date as endDate, e.promo_price as promoPrice,
                   coalesce(e.regular_price, p.sale_price) as regularPrice, e.source as source,
                   nx.start_date as nextFrom, nx.end_date as nextTo, nx.promo_price as nextPrice,
                   r.id as removalId, r.removed_at as removedAt, u.display_name as removedBy
            from ending e
            left join lateral (
                select n.start_date, n.end_date, n.promo_price
                from periods n
                where n.itm8 = e.itm8 and n.end_date > e.end_date and n.start_date <= e.end_date + 1
                order by (n.promo_price = e.promo_price) desc, n.start_date, n.end_date desc
                limit 1) nx on true
            left join products p on p.store_id = :storeId and p.itm8 = e.itm8
            left join nomenclatures nm on nm.store_id = :storeId and nm.code = p.region_code
            left join promotion_removals r on r.store_id = :storeId and r.itm8 = e.itm8 and r.end_date = e.end_date
                and r.cancelled_at is null
            left join users u on u.id = r.removed_by
            where nx.promo_price is null or nx.promo_price <> e.promo_price
            order by e.end_date, p.region_code nulls last, coalesce(p.name, e.promo_name), e.itm8""",
            nativeQuery = true)
    List<EndingRow> findEnding(UUID storeId, LocalDate dateFrom, LocalDate dateTo);

    @Query("""
            select r from PromotionRemoval r
            where r.storeId = :storeId and r.itm8 = :itm8 and r.endDate = :endDate and r.cancelledAt is null""")
    Optional<PromotionRemoval> findActive(UUID storeId, String itm8, LocalDate endDate);

    @Query("""
            select r from PromotionRemoval r
            where r.id = :id and r.storeId = :storeId and r.cancelledAt is null""")
    Optional<PromotionRemoval> findActiveInStore(UUID storeId, UUID id);
}
