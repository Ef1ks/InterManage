package com.intermanage.backend.promotion.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.dataentry.repository.DataEntryCatalogRepository;
import com.intermanage.backend.promotion.entity.PromotionImport;

/** Ceny artykułów do ustawiania promocji. */
public interface PromotionSetupRepository extends JpaRepository<PromotionImport, UUID> {

    interface ArticlePrices {
        String getItm8();

        BigDecimal getRegularPrice();

        BigDecimal getLastPurchasePrice();

        LocalDateTime getLastPurchaseDate();

        BigDecimal getCatalogPurchasePrice();
    }

    /**
     * Cena zwykła i ostatnia cena zakupu artykułów. Trwająca promocja rozpoczęta przed raportem kartoteki zostawia
     * w {@code products.sale_price} cenę promocyjną, więc wtedy cena zwykła idzie z listy promocji albo z plików kasy
     * (promocje założone ręcznie są tylko tam). Ostatnia cena zakupu: wartość / ilość z ostatniego przyjęcia PZ,
     * bez linii gratisowych (wartość 0).
     */
    @Query(value = "with " + DataEntryCatalogRepository.ARTICLE_LINES + """
            , last_purchase as (
                select distinct on (a.article) a.article as itm8, l.purchase_value / l.quantity as price,
                    d.document_date as document_date
                from article_lines a
                join document_lines l on l.id = a.id
                join documents d on d.id = l.document_id and d.error_marked_at is null
                where d.store_id = :storeId and d.type = 'PZ' and l.quantity > 0 and l.purchase_value > 0
                order by a.article, d.document_date desc, d.number desc
            )
            select p.itm8 as itm8, coalesce(lp.regular_sale_price, tp.regular_price, p.sale_price) as regularPrice,
                u.price as lastPurchasePrice, u.document_date as lastPurchaseDate,
                p.purchase_price as catalogPurchasePrice
            from products p
            left join last_purchase u on u.itm8 = p.itm8
            left join lateral (
                select pr.regular_sale_price from promotions pr
                where pr.store_id = p.store_id and pr.itm8 = p.itm8 and pr.promo_price = p.sale_price
                    and pr.start_date <= cast(:today as date) and pr.effective_end >= cast(:today as date)
                order by pr.effective_end desc limit 1) lp on true
            left join lateral (
                select t.regular_price from till_promotions t
                where t.store_id = p.store_id and t.itm8 = p.itm8 and t.promo_price = p.sale_price
                    and t.promo_from <= cast(:today as date) and t.promo_to >= cast(:today as date)
                order by t.file_time desc limit 1) tp on true
            where p.store_id = :storeId and p.itm8 in (:itm8s)""", nativeQuery = true)
    List<ArticlePrices> findPrices(UUID storeId, Collection<String> itm8s, LocalDate today);

    interface AveragePurchase {
        String getItm8();

        BigDecimal getPrice();

        int getDeliveries();
    }

    /**
     * Średnia cena zakupu netto artykułów z przyjęć PZ od {@code since}, ważona ilością, bez linii gratisowych
     * (wartość 0) i bez przyjęcia tej faktury (po jej numerze albo przypięciu), żeby było z czym porównać jej cenę.
     */
    @Query(value = "with " + DataEntryCatalogRepository.ARTICLE_LINES + """
            select a.article as itm8, sum(l.purchase_value) / sum(l.quantity) as price,
                cast(count(distinct d.id) as integer) as deliveries
            from article_lines a
            join document_lines l on l.id = a.id
            join documents d on d.id = l.document_id and d.error_marked_at is null
            where d.store_id = :storeId and d.type = 'PZ' and l.quantity > 0 and l.purchase_value > 0
                and d.document_date >= cast(:since as date)
                and upper(coalesce(d.supplier_document_number, '')) <> upper(:invoiceNumber)
                and not exists (select 1 from document_ksef_invoices k
                    where k.document_id = d.id and k.invoice_id = :invoiceId and k.unlinked_at is null)
            group by a.article""", nativeQuery = true)
    List<AveragePurchase> findAveragePurchases(UUID storeId, Collection<String> itm8s, LocalDate since,
            String invoiceNumber, UUID invoiceId);

    interface ActivePromotion {
        BigDecimal getPromoPrice();

        LocalDate getPromoFrom();

        LocalDate getPromoTo();

        BigDecimal getRegularPrice();
    }

    /**
     * Promocja artykułu trwająca dziś z listy promocji albo z plików kasy, z ceną zwykłą; najpierw lista (ma cenę
     * zwykłą z Mercalys), potem najnowszy plik kasy. Pusta lista = bez promocji.
     */
    @Query(value = """
            select promo_price as promoPrice, promo_from as promoFrom, promo_to as promoTo,
                regular_price as regularPrice
            from (
                select pr.promo_price, pr.start_date as promo_from, pr.effective_end as promo_to,
                    pr.regular_sale_price as regular_price, 0 as rank, pr.effective_end as sort_time
                from promotions pr
                where pr.store_id = :storeId and pr.itm8 = :itm8 and pr.promo_price is not null
                    and pr.start_date <= cast(:today as date) and pr.effective_end >= cast(:today as date)
                union all
                select t.promo_price, t.promo_from, t.promo_to, t.regular_price, 1, cast(t.file_time as date)
                from till_promotions t
                where t.store_id = :storeId and t.itm8 = :itm8
                    and t.promo_from <= cast(:today as date) and t.promo_to >= cast(:today as date)
            ) e
            order by rank, sort_time desc
            limit 1""", nativeQuery = true)
    List<ActivePromotion> findActivePromotion(UUID storeId, String itm8, LocalDate today);

    /**
     * Ostatnia promocja artykułu w kasie: trwająca albo najpóźniej rozpoczęta z listy promocji i z plików kasy (przy
     * tej samej dacie najpierw lista, jak w {@link #findActivePromotion}); bez przyszłych i odwołanych przed startem.
     */
    @Query(value = """
            select promo_price as promoPrice, promo_from as promoFrom, promo_to as promoTo,
                regular_price as regularPrice
            from (
                select pr.promo_price, pr.start_date as promo_from, pr.effective_end as promo_to,
                    pr.regular_sale_price as regular_price, 0 as rank
                from promotions pr
                where pr.store_id = :storeId and pr.itm8 = :itm8 and pr.promo_price is not null
                    and pr.start_date <= cast(:today as date) and pr.effective_end >= pr.start_date
                union all
                select t.promo_price, t.promo_from, t.promo_to, t.regular_price, 1
                from till_promotions t
                where t.store_id = :storeId and t.itm8 = :itm8 and t.promo_from <= cast(:today as date)
            ) e
            order by promo_from desc, rank, promo_to desc
            limit 1""", nativeQuery = true)
    List<ActivePromotion> findLastPromotion(UUID storeId, String itm8, LocalDate today);
}
