package com.intermanage.backend.shelf.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.shelf.entity.ProductBatch;

public interface ProductBatchRepository extends JpaRepository<ProductBatch, UUID> {

    /** Partia z kartoteką i sprzedażą artykułu (z artykułami połączonymi) od dnia partii. */
    interface BatchRow {
        UUID getId();

        String getItm8();

        String getEan();

        String getName();

        String getBrand();

        String getSubfamilyCode();

        BigDecimal getStock();

        LocalDate getExpiryDate();

        BigDecimal getInitialQty();

        BigDecimal getCurrentQty();

        BigDecimal getLegacyQty();

        String getStatus();

        String getSource();

        LocalDate getSalesFrom();

        Instant getConfirmedAt();

        Instant getCreatedAt();

        Instant getUpdatedAt();

        BigDecimal getSold();
    }

    String ROWS = """
            select b.id as id, b.itm8 as itm8, p.ean as ean, p.name as name, p.brand as brand,
                   p.subfamily_code as subfamilyCode, p.stock as stock, b.expiry_date as expiryDate,
                   b.initial_qty as initialQty, b.current_qty as currentQty, b.legacy_qty_reported as legacyQty,
                   b.status as status, b.source as source, b.sales_from as salesFrom, b.confirmed_at as confirmedAt,
                   b.created_at as createdAt, b.updated_at as updatedAt,
                   coalesce((select sum(x.quantity) from (
                       select s.quantity from sales s
                       where s.store_id = b.store_id and s.itm8 = b.itm8 and s.sale_date >= b.sales_from
                       union all
                       select s.quantity from article_merges m
                       join sales s on s.store_id = m.store_id and s.itm8 = m.alias_itm8
                            and s.sale_date >= b.sales_from
                            and m.until_day is not distinct from article_line_epoch(m.store_id, s.itm8, s.ean, s.sale_date)
                       where m.store_id = b.store_id and m.main_itm8 = b.itm8 and m.ended_at is null) x), 0) as sold
            from product_batches b
            left join products p on p.store_id = b.store_id and p.itm8 = b.itm8
            where b.store_id = :storeId""";

    @Query(value = ROWS + " and b.status in ('ACTIVE', 'DISCOUNTED') order by b.expiry_date, p.name",
            nativeQuery = true)
    List<BatchRow> findOpenRows(UUID storeId);

    @Query(value = ROWS + " and b.status not in ('ACTIVE', 'DISCOUNTED') order by b.updated_at desc limit 300",
            nativeQuery = true)
    List<BatchRow> findRecentClosedRows(UUID storeId);

    @Query(value = ROWS + " and b.id in (:ids)", nativeQuery = true)
    List<BatchRow> findRows(UUID storeId, Collection<UUID> ids);

    @Query(value = "select max(s.sale_date) from sales s where s.store_id = :storeId", nativeQuery = true)
    LocalDate findLastSaleDate(UUID storeId);

    @Query("select b from ProductBatch b where b.storeId = :storeId and b.id = :id")
    Optional<ProductBatch> findInStore(UUID storeId, UUID id);

    @Query("""
            select b from ProductBatch b where b.storeId = :storeId and b.itm8 = :itm8
              and b.status in (com.intermanage.backend.shelf.entity.BatchStatus.ACTIVE,
                               com.intermanage.backend.shelf.entity.BatchStatus.DISCOUNTED)
            order by b.expiryDate""")
    List<ProductBatch> findOpen(UUID storeId, String itm8);

    @Query("""
            select b from ProductBatch b where b.storeId = :storeId
              and b.status in (com.intermanage.backend.shelf.entity.BatchStatus.ACTIVE,
                               com.intermanage.backend.shelf.entity.BatchStatus.DISCOUNTED)
            order by b.itm8, b.expiryDate""")
    List<ProductBatch> findAllOpen(UUID storeId);

    @Query("select b.sourceKey from ProductBatch b where b.storeId = :storeId and b.sourceKey in :keys")
    List<String> findExistingSourceKeys(UUID storeId, Collection<String> keys);

    /**
     * Artykuł z kartoteki dla linii dostawy z bazy: ITM8 z pliku (8 cyfr, w kartotece 13 z zerami), a bez trafienia
     * EAN (główny albo obowiązujący multikod), bo baza wysyła część towaru pod własnym ITM8.
     */
    interface CatalogMatch {
        String getKey();

        String getItm8();

        UUID getProductId();
    }

    @Query(value = """
            with keys as (
                select unnest(cast(:itm8s as text[])) as itm8, unnest(cast(:eans as text[])) as ean,
                       unnest(cast(:keys as text[])) as key
            )
            select k.key as key, coalesce(pi.itm8, pe.itm8, pc.itm8) as itm8,
                   coalesce(pi.id, pe.id, pc.id) as productId
            from keys k
            left join lateral (select p.id, p.itm8 from products p where p.store_id = :storeId
                               and p.itm8 = lpad(k.itm8, 13, '0') limit 1) pi on true
            left join lateral (select p.id, p.itm8 from products p where pi.id is null and p.store_id = :storeId
                               and k.ean <> '' and p.ean = lpad(k.ean, 13, '0')
                               limit 1) pe on true
            left join lateral (select p.id, p.itm8 from product_codes c
                               join products p on p.store_id = c.store_id and p.itm8 = c.itm8
                               where pi.id is null and pe.id is null and c.store_id = :storeId and c.current
                                 and k.ean <> '' and c.ean = lpad(k.ean, 13, '0') limit 1) pc on true""",
            nativeQuery = true)
    List<CatalogMatch> matchCatalog(UUID storeId, String[] keys, String[] itm8s, String[] eans);
}
