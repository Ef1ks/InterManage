package com.intermanage.backend.pricecheck.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.intermanage.backend.pricecheck.entity.CadencierImport;

/** Cena sprzedaży wybranych artykułów sklepu: zwykła (katalogowa) i promocja trwająca dziś. */
public interface ShelfPriceRepository extends Repository<CadencierImport, UUID> {

    interface ShelfPrice {
        String getItm8();

        BigDecimal getRegularPrice();

        /** Cena promocji trwającej dziś, też z gazetki; {@code null} bez promocji. */
        BigDecimal getPromoPrice();

        LocalDate getPromoFrom();

        LocalDate getPromoTo();
    }

    /**
     * Ceny jak w {@link ArticleMarginRepository#findArticleMargins}: {@code products.sale_price}, a gdy kartoteka
     * trzyma w niej cenę promocji (trwającej albo już skończonej), cena zwykła tej promocji z listy promocji albo z
     * plików kasy.
     */
    @Query(value = """
            select p.itm8 as itm8,
                   coalesce(lr.regular, tr.regular, er.regular, p.sale_price) as regularPrice,
                   case when lr.regular is not null or tr.regular is not null then p.sale_price
                        when t.active then p.promo_price
                        else ln.promo_price end as promoPrice,
                   case when lr.regular is not null then lr.start_date
                        when tr.regular is not null then tr.promo_from
                        when t.active then p.promo_from
                        else ln.start_date end as promoFrom,
                   case when lr.regular is not null then lr.effective_end
                        when tr.regular is not null then tr.promo_to
                        when t.active then p.promo_to
                        else ln.effective_end end as promoTo
            from products p
            cross join lateral (
                select p.promo_price is not null and p.promo_to >= cast(:today as date)
                       and (p.promo_from is null or p.promo_from <= cast(:today as date)) as active) t
            left join lateral (
                select pr.regular_sale_price as regular, pr.start_date, pr.effective_end
                from promotions pr
                where pr.store_id = p.store_id and pr.itm8 = p.itm8 and pr.promo_price = p.sale_price
                  and pr.start_date <= cast(:today as date) and pr.effective_end >= cast(:today as date)
                order by pr.effective_end desc limit 1) lr on true
            left join lateral (
                select x.regular_price as regular, x.promo_from, x.promo_to
                from till_promotions x
                where x.store_id = p.store_id and x.itm8 = p.itm8 and x.promo_price = p.sale_price
                  and x.promo_from <= cast(:today as date) and x.promo_to >= cast(:today as date)
                order by x.file_time desc limit 1) tr on true
            left join lateral (
                select pr.promo_price, pr.start_date, pr.effective_end
                from promotions pr
                where pr.store_id = p.store_id and pr.itm8 = p.itm8
                  and pr.start_date <= cast(:today as date) and pr.effective_end >= cast(:today as date)
                order by pr.effective_end desc limit 1) ln on true
            left join lateral (
                select greatest(coalesce(
                    (select x.regular_price from till_promotions x
                     where x.store_id = p.store_id and x.itm8 = p.itm8 and x.promo_price = p.promo_price
                       and x.promo_to = p.promo_to
                     order by x.file_time desc limit 1),
                    (select pr.regular_sale_price from promotions pr
                     where pr.store_id = p.store_id and pr.itm8 = p.itm8 and pr.promo_price = p.promo_price
                       and pr.end_date = p.promo_to
                     order by pr.start_date desc limit 1)), p.sale_price) as regular
                where p.promo_price = p.sale_price and p.promo_to < cast(:today as date)) er on true
            where p.store_id = :storeId and p.itm8 = any (cast(:itm8s as text[])) and p.sale_price > 0
            """, nativeQuery = true)
    List<ShelfPrice> findShelfPrices(UUID storeId, String[] itm8s, LocalDate today);
}
