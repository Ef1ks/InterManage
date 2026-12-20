package com.intermanage.backend.offer.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.Repository;

import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.sales.entity.Sale;

/** Dane sklepu do ofert hurtowni: artykuły po EAN-ie oraz dostawa i sprzedaż po zamówieniu. */
public interface OfferStoreRepository extends Repository<Sale, Sale.Key> {

    interface StoreArticle {
        String getKey();

        String getItm8();

        String getName();

        BigDecimal getStock();

        BigDecimal getPurchasePrice();

        BigDecimal getSalePrice();

        boolean getCadencier();
    }

    /**
     * Artykuł sklepu dla każdego EAN-u (bez zer wiodących), w kolejności jak {@code DataEntryCatalogRepository.findByEans}:
     * bieżący EAN, multikod, dawna para, której sklep nie wycofał. Cena sprzedaży to cena na kasie (też promocyjna).
     */
    @Query(value = """
            with keys as materialized (select distinct unnest(cast(:keys as varchar[])) as key),
            latest as (select i.id from product_imports i where i.store_id = :storeId
                       order by i.report_generated_at desc limit 1),
            hits as materialized (
                select k.key, p.id, case when p.last_seen_import_id = (select id from latest) then 0 else 2 end as rank
                from keys k join products p on p.store_id = :storeId and ltrim(p.ean, '0') = k.key
                union all
                select k.key, p.id, 1
                from keys k
                join product_codes c on c.store_id = :storeId and c.current and ltrim(c.ean, '0') = k.key
                join products p on p.store_id = :storeId and p.itm8 = c.itm8
                union all
                select k.key, p.id, 2
                from keys k
                join product_eans pe on ltrim(pe.ean, '0') = k.key
                join products p on p.id = pe.product_id and p.store_id = :storeId
                where not exists (select 1 from product_codes rc
                                  where rc.store_id = :storeId and rc.itm8 = p.itm8 and not rc.current
                                    and ltrim(rc.ean, '0') = k.key)
            )
            select distinct on (h.key) h.key as key, p.itm8 as itm8, p.name as name, p.stock as stock,
                   p.purchase_price as purchasePrice,
                   case when p.promo_price is not null and p.promo_to >= cast(:today as date)
                        and (p.promo_from is null or p.promo_from <= cast(:today as date)) then p.promo_price
                        else p.sale_price end as salePrice,
                   exists (select 1 from cadencier_items c
                           where c.store_id = p.store_id and c.itm8 = p.itm8) as cadencier
            from hits h join products p on p.id = h.id
            order by h.key, h.rank, p.updated_at desc
            """, nativeQuery = true)
    List<StoreArticle> findArticles(UUID storeId, String[] keys, LocalDate today);

    interface DayDelivery {
        String getItm8();

        LocalDate getDay();

        String getSupplierCode();

        String getSupplierName();

        /** Przyjęcie PZ; {@code false}: towar z innego sklepu (MM), liczy się tylko do dni na stanie. */
        boolean getPurchase();

        BigDecimal getQuantity();

        BigDecimal getPurchaseValue();
    }

    /**
     * Dostawy artykułów od {@code since}, dzień i dostawca, z korektami przypiętymi do przyjęcia (korekta zerująca
     * ilość zostawia liczby z bonu). Linia należy do artykułu po krajowym ITM8, a pod lokalnym kodem {@code 99…} albo
     * kodem dostawcy po EAN-ie: lokalny ITM8 sklep daje z czasem innemu towarowi. Zapytania koszyka i brakującego
     * asortymentu odtwarzają to dokładniej, ale przy kilkunastu tysiącach artykułów liczą się ponad 25 s.
     */
    @Query(value = """
            with articles as materialized (
                select * from unnest(cast(:itm8s as varchar[]), cast(:keys as varchar[])) as x(itm8, key)
            ), by_itm8 as materialized (
                select distinct itm8 from articles where ltrim(itm8, '0') not like '99%'
            ), by_ean as materialized (
                select key, min(itm8) as itm8 from articles group by key
            ), lines as materialized (
                select d.id as document_id, cast(d.document_date as date) as day, d.type = 'PZ' as purchase, l.itm8,
                       coalesce(a.itm8, e.itm8) as article, coalesce(ltrim(btrim(l.supplier_code), '0'), '') as code,
                       btrim(l.supplier_name) as name, abs(l.quantity) as quantity,
                       abs(coalesce(l.purchase_value, 0)) as value
                from documents d
                join document_lines l on l.document_id = d.id
                left join by_itm8 a on a.itm8 = l.itm8
                left join by_ean e on a.itm8 is null and e.key = ltrim(btrim(l.ean), '0')
                where d.store_id = :storeId and d.error_marked_at is null and d.document_date >= :since
                  and (d.type = 'PZ' and l.quantity > 0 or d.type = 'MM' and l.quantity < 0)
                  and coalesce(a.itm8, e.itm8) is not null
            ), fixes as materialized (
                select c.delivery_id, cl.itm8, sum(cl.quantity) as quantity, sum(cl.purchase_value) as value
                from delivery_corrections c
                join documents cd on cd.id = c.delivery_id and cd.store_id = :storeId and cd.document_date >= :since
                join document_lines cl on cl.document_id = c.correction_id
                where c.unlinked_at is null
                group by 1, 2
            ), priced as (
                select l.article, l.day, l.purchase, l.code, max(l.name) as name, sum(l.quantity) as quantity,
                       sum(l.value) as value, coalesce(max(f.quantity), 0) as fix_quantity,
                       coalesce(max(f.value), 0) as fix_value
                from lines l left join fixes f on l.purchase and f.delivery_id = l.document_id and f.itm8 = l.itm8
                group by l.article, l.day, l.purchase, l.code, l.document_id, l.itm8
            )
            select article as itm8, day as day, code as supplierCode, max(name) as supplierName, purchase as purchase,
                   sum(case when quantity + fix_quantity > 0 then quantity + fix_quantity else quantity end) as quantity,
                   sum(case when quantity + fix_quantity > 0 then value + fix_value else value end) as purchaseValue
            from priced
            group by article, day, code, purchase
            """, nativeQuery = true)
    List<DayDelivery> findDayDeliveries(UUID storeId, LocalDateTime since, String[] itm8s, String[] keys);

    interface Delivered {
        String getItm8();

        LocalDate getDay();

        BigDecimal getQuantity();
    }

    /** Przyjęcia PZ artykułów od {@code since} do {@code until} od dostawców spoza bazy, dzień po dniu. */
    @Query(value = DocumentLineRepository.DELIVERED_LINES + """
            select itm8, cast(document_date as date) as day, sum(quantity) as quantity
            from delivered
            where itm8 = any (cast(:itm8s as varchar[])) and document_date < :until
              and coalesce(ltrim(btrim(supplier_code), '0'), '') <> all (cast(:baseCodes as varchar[]))
            group by 1, 2
            order by 2
            """, nativeQuery = true)
    List<Delivered> findDeliveries(UUID storeId, LocalDateTime since, LocalDateTime until, String[] itm8s,
            String[] baseCodes);

    interface SoldSince {
        String getItm8();

        BigDecimal getQuantity();

        BigDecimal getSaleGross();

        BigDecimal getMargin();
    }

    /** Sprzedaż artykułu od jego dnia dostawy ({@code days}: RRRR-MM-DD w kolejności {@code itm8s}). */
    @Query(value = """
            select s.itm8 as itm8, sum(s.quantity) as quantity, sum(s.sale_value_gross) as saleGross,
                   sum(s.margin_value) as margin
            from unnest(cast(:itm8s as varchar[]), cast(:days as varchar[])) as x(itm8, day)
            join sales_by_article s on s.store_id = :storeId and s.itm8 = x.itm8
                                   and s.sale_date >= cast(x.day as date)
            group by s.itm8
            """, nativeQuery = true)
    List<SoldSince> findSoldSince(UUID storeId, String[] itm8s, String[] days);
}
