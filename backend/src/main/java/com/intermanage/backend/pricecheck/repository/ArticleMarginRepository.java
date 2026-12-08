package com.intermanage.backend.pricecheck.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.leaflet.repository.PromoLeafletRepository;
import com.intermanage.backend.pricecheck.entity.CadencierImport;

/** Marże artykułów kartoteki z aktualnych cen: raport artykułów z za niską marżą i aktualnych promocji. */
public interface ArticleMarginRepository extends Repository<CadencierImport, UUID> {

    interface ArticleMargin {
        String getItm8();

        String getEan();

        String getName();

        String getBrand();

        String getNomenclatureCode();

        String getRegionCode();

        Short getVatRate();

        BigDecimal getRegularPrice();

        BigDecimal getPromoPrice();

        LocalDate getPromoFrom();

        LocalDate getPromoTo();

        /** {@code LIST} lista promocji, {@code TILL} pliki kasy; pusta bez promocji. */
        String getPromoSource();

        BigDecimal getLastPurchasePrice();

        LocalDateTime getLastPurchaseDate();

        String getSupplierCode();

        String getSupplierName();

        BigDecimal getCatalogPurchasePrice();

        BigDecimal getSoldQuantity();

        boolean getCadencier();

        BigDecimal getCadencierPrice();

        /** Na bieżącej liście cadencier sklepu, także bez CENA_CAD w kartotece. */
        boolean getCadencierListed();

        boolean getLeaflet();

        /** Ostatnie przyjęcie PZ w okresie filtra przyjęcia; puste bez filtra. */
        LocalDateTime getPeriodDeliveryDate();

        /** Sprzedana ilość od dnia {@link #getPeriodDeliveryDate()} (włącznie) do dziś; pusta bez filtra przyjęcia. */
        BigDecimal getSoldSinceDelivery();
    }

    /**
     * Artykuły sklepu z ceną sprzedaży, które żyją: sprzedane w {@code :soldFrom}..{@code :soldTo} ({@code soldQuantity};
     * pełne miesiące {@code :soldMonthFrom}..{@code :soldMonthTo} z sum miesięcznych, brzegi ze sprzedaży dziennej) albo
     * przyjęte na PZ od {@code :deliveredSince} (cena zakupu z przyjęcia od {@code :since}). Z {@code :soldFilter} albo
     * {@code :deliveryFilter} (filtry raportu) zamiast tego muszą spełnić każdy włączony warunek: sprzedaż w okresie,
     * przyjęcie PZ w {@code :deliveredSince}..{@code :deliveredUntil} (koniec bez niego; {@code periodDeliveryDate} to
     * ostatnie takie przyjęcie, a {@code soldSinceDelivery} sprzedaż od jego dnia). I są w najnowszym
     * raporcie kartoteki: artykułu, którego w nim zabrakło (EAN przeszedł na nowy ITM8), już się nie sprzedaje, a jego
     * cena w kartotece zostaje stara. Flaga aktywności i stan z kartoteki nic tu nie mówią (stany
     * się nie zgadzają), więc się ich nie używa. {@code regularPrice}: aktualna cena zwykła na kasie
     * ({@code products.sale_price}; gdy kartoteka trzyma cenę promocji, która już się skończyła, a kasa nie przysłała
     * jeszcze pliku z powrotem do zwykłej, cena zwykła tej promocji; gdy jest w niej trwająca promocja rozpoczęta przed
     * raportem kartoteki, cena zwykła
     * z listy promocji albo z plików kasy, jak w raporcie marż poza normą); {@code promoPrice} / {@code promoFrom} /
     * {@code promoTo}: promocja trwająca {@code :today}. {@code lastPurchasePrice}: wartość / ilość z ostatniego
     * przyjęcia PZ od {@code :since} (bez gratisów, po korektach przypiętych do przyjęcia jak w raporcie marż poza
     * normą; przyjęcie, w którym po korekcie artykułu nie ma, się nie liczy; linia z lokalnym ITM8 dostawcy należy do
     * artykułu po EAN-ie), z dostawcą linii. VAT z kodu stawki, bez niego z ostatniego przyjęcia. {@code leaflet}:
     * artykuł jest dziś w gazetce (utrzymanie cen z centrali). {@code cadencier}: aktywny w cadencier z CENA_CAD.
     */
    @Query(value = DocumentLineRepository.STORE_ARTICLE_EANS + """
            , lines as (
                select d.id as document_id, d.document_date, d.number as document_number, l.itm8 as line_itm8,
                       coalesce(mm.main_itm8, p.itm8, e.itm8) as itm8,
                       max(l.supplier_code) as supplier_code, max(l.supplier_name) as supplier_name,
                       max(l.vat_rate) as vat_rate, sum(l.quantity) as quantity,
                       sum(l.purchase_value) as purchase_value
                from document_lines l
                join documents d on d.id = l.document_id and d.error_marked_at is null
                left join products p on p.store_id = :storeId and p.itm8 = l.itm8
                left join merged mm on mm.alias_itm8 = l.itm8
                                    and mm.until_day is not distinct from article_line_epoch(:storeId, l.itm8, l.ean,
                                                                          cast(d.document_date as date))
                left join article_eans e on p.id is null and e.ean = ltrim(btrim(l.ean), '0')
                where d.store_id = :storeId and d.type = 'PZ' and l.quantity > 0 and l.purchase_value > 0
                  and d.document_date >= :since
                group by d.id, d.document_date, d.number, l.itm8, coalesce(mm.main_itm8, p.itm8, e.itm8)
            ), """ + DocumentLineRepository.DELIVERY_FIXES + """
            , delivered as (
                select l.itm8, l.document_date, l.document_number, l.supplier_code, l.supplier_name, l.vat_rate,
                       (l.purchase_value + coalesce(f.purchase_value, 0))
                           / (l.quantity + coalesce(f.quantity, 0)) as price
                from lines l
                left join fixes f on f.delivery_id = l.document_id and f.itm8 = l.line_itm8
                where l.quantity + coalesce(f.quantity, 0) > 0
                  and l.purchase_value + coalesce(f.purchase_value, 0) > 0
            ), last_purchase as (
                select distinct on (itm8) itm8, price, document_date, supplier_code, supplier_name, vat_rate
                from delivered where itm8 is not null
                order by itm8, document_date desc, length(document_number) desc, document_number desc
            ), leaflet as (""" + PromoLeafletRepository.ARTICLE_PERIODS + """
            ), in_leaflet as (
                select distinct itm8 from leaflet
                where date_from <= cast(:today as date) and date_to >= cast(:today as date)
            ), list_regular as (
                select distinct on (pr.itm8) pr.itm8, pr.regular_sale_price as regular, pr.start_date,
                       pr.effective_end as end_date
                from promotions pr
                join products p on p.store_id = pr.store_id and p.itm8 = pr.itm8 and pr.promo_price = p.sale_price
                where pr.store_id = :storeId
                  and pr.start_date <= cast(:today as date) and pr.effective_end >= cast(:today as date)
                order by pr.itm8, pr.effective_end desc
            ), till_regular as (
                select distinct on (t.itm8) t.itm8, t.regular_price as regular, t.promo_from, t.promo_to
                from till_promotions t
                join products p on p.store_id = t.store_id and p.itm8 = t.itm8 and t.promo_price = p.sale_price
                where t.store_id = :storeId
                  and t.promo_from <= cast(:today as date) and t.promo_to >= cast(:today as date)
                order by t.itm8, t.file_time desc
            ), list_now as (
                select distinct on (pr.itm8) pr.itm8, pr.promo_price, pr.start_date, pr.effective_end as end_date
                from promotions pr
                where pr.store_id = :storeId
                  and pr.start_date <= cast(:today as date) and pr.effective_end >= cast(:today as date)
                order by pr.itm8, pr.effective_end desc
            ), ended_regular as (
                select p.itm8, greatest(coalesce(
                    (select t.regular_price from till_promotions t
                     where t.store_id = p.store_id and t.itm8 = p.itm8 and t.promo_price = p.promo_price
                       and t.promo_to = p.promo_to
                     order by t.file_time desc limit 1),
                    (select pr.regular_sale_price from promotions pr
                     where pr.store_id = p.store_id and pr.itm8 = p.itm8 and pr.promo_price = p.promo_price
                       and pr.end_date = p.promo_to
                     order by pr.start_date desc limit 1)), p.sale_price) as regular
                from products p
                where p.store_id = :storeId and p.promo_price is not null and p.promo_price = p.sale_price
                  and p.promo_to < cast(:today as date)
            ), sold as (
                select x.itm8, sum(x.quantity) as quantity
                from (
                    select m.itm8, m.quantity
                    from sales_monthly m
                    where m.store_id = :storeId and m.month >= cast(:soldMonthFrom as date)
                      and m.month < cast(:soldMonthTo as date)
                    union all
                    select s.itm8, s.quantity
                    from sales s
                    where s.store_id = :storeId
                      and s.sale_date between cast(:soldFrom as date) and cast(:soldTo as date)
                      and (s.sale_date < cast(:soldMonthFrom as date) or s.sale_date >= cast(:soldMonthTo as date))
                ) x
                group by x.itm8
            ), period_delivery as (
                select d.itm8, max(d.document_date) as delivered_at
                from delivered d
                where cast(:deliveryFilter as boolean) and d.itm8 is not null
                  and d.document_date >= :deliveredSince and d.document_date < :deliveredUntil
                group by d.itm8
            ), sold_since_delivery as (
                select s.itm8, sum(s.quantity) as quantity
                from period_delivery pd
                join sales s on s.store_id = :storeId and s.itm8 = pd.itm8
                    and s.sale_date >= cast(pd.delivered_at as date)
                group by s.itm8
            ), articles as (
                select p.*, s.quantity as sold_quantity,
                       p.promo_price is not null and p.promo_to >= cast(:today as date)
                           and (p.promo_from is null or p.promo_from <= cast(:today as date)) as till_promo
                from products p
                left join sold s on s.itm8 = p.itm8
                where p.store_id = :storeId and p.sale_price > 0
                  and p.last_seen_import_id = (select i.id from product_imports i where i.store_id = :storeId
                                               order by i.report_generated_at desc limit 1)
                  and case when cast(:soldFilter as boolean) or cast(:deliveryFilter as boolean) then
                          (not cast(:soldFilter as boolean) or s.itm8 is not null)
                          and (not cast(:deliveryFilter as boolean)
                               or exists (select 1 from period_delivery pd where pd.itm8 = p.itm8))
                      else s.itm8 is not null or exists (select 1 from last_purchase u
                                                         where u.itm8 = p.itm8 and u.document_date >= :deliveredSince)
                      end
            )
            select p.itm8 as itm8, p.ean as ean, p.name as name, p.brand as brand,
                   p.subfamily_code as nomenclatureCode, p.region_code as regionCode,
                   cast(coalesce(case p.vat_code when 1 then 23 when 2 then 8 when 6 then 5 end, u.vat_rate)
                        as smallint) as vatRate,
                   coalesce(lr.regular, tr.regular, er.regular, p.sale_price) as regularPrice,
                   case when lr.itm8 is not null or tr.itm8 is not null then p.sale_price
                        when p.till_promo then p.promo_price
                        else ln.promo_price end as promoPrice,
                   case when lr.itm8 is not null then lr.start_date
                        when tr.itm8 is not null then tr.promo_from
                        when p.till_promo then p.promo_from
                        else ln.start_date end as promoFrom,
                   case when lr.itm8 is not null then lr.end_date
                        when tr.itm8 is not null then tr.promo_to
                        when p.till_promo then p.promo_to
                        else ln.end_date end as promoTo,
                   case when lr.itm8 is not null then 'LIST'
                        when tr.itm8 is not null or p.till_promo then 'TILL'
                        when ln.itm8 is not null then 'LIST' end as promoSource,
                   u.price as lastPurchasePrice, u.document_date as lastPurchaseDate,
                   u.supplier_code as supplierCode, u.supplier_name as supplierName,
                   p.purchase_price as catalogPurchasePrice, p.sold_quantity as soldQuantity,
                   coalesce(p.cadencier_price > 0 and c.itm8 is not null, false) as cadencier,
                   case when p.cadencier_price > 0 and c.itm8 is not null then p.cadencier_price end as cadencierPrice,
                   c.itm8 is not null as cadencierListed,
                   g.itm8 is not null as leaflet,
                   pd.delivered_at as periodDeliveryDate,
                   case when pd.itm8 is not null then coalesce(sd.quantity, 0) end as soldSinceDelivery
            from articles p
            left join period_delivery pd on pd.itm8 = p.itm8
            left join sold_since_delivery sd on sd.itm8 = p.itm8
            left join last_purchase u on u.itm8 = p.itm8
            left join cadencier_items c on c.store_id = p.store_id and c.itm8 = p.itm8
            left join in_leaflet g on g.itm8 = p.itm8
            left join list_regular lr on lr.itm8 = p.itm8
            left join till_regular tr on tr.itm8 = p.itm8
            left join list_now ln on ln.itm8 = p.itm8
            left join ended_regular er on er.itm8 = p.itm8
            """, nativeQuery = true)
    List<ArticleMargin> findArticleMargins(UUID storeId, LocalDateTime since, LocalDateTime deliveredSince,
            LocalDateTime deliveredUntil, boolean deliveryFilter, LocalDate soldFrom, LocalDate soldTo,
            LocalDate soldMonthFrom, LocalDate soldMonthTo, boolean soldFilter, LocalDate today,
            LocalDate dataFrom, LocalDate dataTo);
}
