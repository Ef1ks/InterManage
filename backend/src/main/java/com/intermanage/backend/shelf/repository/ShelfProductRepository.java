package com.intermanage.backend.shelf.repository;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.shelf.entity.ShelfProduct;

public interface ShelfProductRepository extends JpaRepository<ShelfProduct, UUID> {

    /** Produkt na półce z danymi z kartoteki i otwartymi partiami. */
    interface ShelfItemRow {
        UUID getId();

        UUID getShelfId();

        String getItm8();

        String getEan();

        String getName();

        String getBrand();

        String getSubfamilyCode();

        String getSubfamilyName();

        BigDecimal getStock();

        Long getOpenBatches();

        LocalDate getNearestExpiry();
    }

    /** Produkt na półce dla kolektora (z nazwą i EAN-em z kartoteki). */
    interface CollectorItemRow {
        UUID getShelfId();

        String getItm8();

        String getEan();

        String getName();
    }

    @Query(value = """
            select sp.shelf_id as shelfId, sp.itm8 as itm8, p.ean as ean, p.name as name
            from shelf_products sp
            join shelf_shelves sh on sh.id = sp.shelf_id and sh.deleted_at is null
            join shelf_map_elements e on e.id = sh.element_id and e.deleted_at is null
            left join products p on p.store_id = sp.store_id and p.itm8 = sp.itm8
            where sp.store_id = :storeId and sp.removed_at is null
            order by sp.shelf_id, p.name""", nativeQuery = true)
    List<CollectorItemRow> findCollectorItems(UUID storeId);

    /** Gdzie stoi produkt: półka, element, alejka i odcinek (do kolejności obchodu). */
    interface LocationRow {
        /** Wpis produktu na półce. */
        UUID getProductId();

        String getItm8();

        UUID getShelfId();

        int getShelfPosition();

        UUID getElementId();

        String getElementName();

        String getElementKind();

        int getElementRoute();

        UUID getAisleId();

        String getAisleName();

        Integer getAisleRoute();

        UUID getSegmentId();

        String getSegmentName();

        Integer getSegmentPosition();
    }

    String LOCATIONS = """
            select sp.id as productId, sp.itm8 as itm8, sh.id as shelfId, sh.position as shelfPosition, e.id as elementId,
                   e.name as elementName, e.kind as elementKind, e.route_order as elementRoute,
                   a.id as aisleId, a.name as aisleName, a.route_order as aisleRoute,
                   sg.id as segmentId, sg.name as segmentName, sg.position as segmentPosition
            from shelf_products sp
            join shelf_shelves sh on sh.id = sp.shelf_id and sh.deleted_at is null
            join shelf_map_elements e on e.id = sh.element_id and e.deleted_at is null
            left join shelf_map_elements a on a.id = e.aisle_id and a.deleted_at is null
            left join shelf_aisle_segments sg on sg.id = e.segment_id and sg.deleted_at is null
            where sp.store_id = :storeId and sp.removed_at is null""";

    @Query(value = LOCATIONS, nativeQuery = true)
    List<LocationRow> findLocations(UUID storeId);

    @Query(value = LOCATIONS + " and sp.itm8 in (:itm8s)", nativeQuery = true)
    List<LocationRow> findLocations(UUID storeId, Collection<String> itm8s);

    @Query(value = """
            select sp.id as id, sp.shelf_id as shelfId, sp.itm8 as itm8, p.ean as ean, p.name as name,
                   p.brand as brand, p.subfamily_code as subfamilyCode, n.name as subfamilyName, p.stock as stock,
                   (select count(*) from product_batches b where b.store_id = sp.store_id and b.itm8 = sp.itm8
                      and b.status in ('ACTIVE', 'DISCOUNTED')) as openBatches,
                   (select min(b.expiry_date) from product_batches b where b.store_id = sp.store_id
                      and b.itm8 = sp.itm8 and b.status in ('ACTIVE', 'DISCOUNTED')) as nearestExpiry
            from shelf_products sp
            left join products p on p.store_id = sp.store_id and p.itm8 = sp.itm8
            left join nomenclatures n on n.store_id = sp.store_id and n.code = p.subfamily_code
            where sp.store_id = :storeId and sp.shelf_id = :shelfId and sp.removed_at is null
            order by p.subfamily_code nulls last, p.name, sp.itm8""", nativeQuery = true)
    List<ShelfItemRow> findOnShelf(UUID storeId, UUID shelfId);

    /**
     * Artykuły z najnowszego raportu kartoteki z wybranych nomenklatur (początek kodu podrodziny), których nie ma
     * jeszcze na tej półce: punkt wyjścia do sprzątania półki.
     */
    @Query(value = """
            select p.itm8 from products p
            where p.store_id = :storeId
              and p.last_seen_import_id = (select i.id from product_imports i where i.store_id = :storeId
                                           order by i.report_generated_at desc limit 1)
              and p.subfamily_code like any (cast(:patterns as text[]))
              and not exists (select 1 from shelf_products sp where sp.shelf_id = :shelfId and sp.itm8 = p.itm8
                                and sp.removed_at is null)
            order by p.subfamily_code, p.name
            limit 5000""", nativeQuery = true)
    List<String> findNomenclatureCandidates(UUID storeId, UUID shelfId, String[] patterns);

    @Query("select p from ShelfProduct p where p.storeId = :storeId and p.id in :ids and p.removedAt is null")
    List<ShelfProduct> findActive(UUID storeId, Collection<UUID> ids);

    @Query("select p from ShelfProduct p where p.storeId = :storeId and p.id in :ids and p.removedAt is not null")
    List<ShelfProduct> findRemoved(UUID storeId, Collection<UUID> ids);

    @Query("select p from ShelfProduct p where p.shelfId = :shelfId and p.itm8 = :itm8 and p.removedAt is null")
    Optional<ShelfProduct> findActive(UUID shelfId, String itm8);

    @Query("select p from ShelfProduct p where p.shelfId in :shelfIds and p.removedAt is null")
    List<ShelfProduct> findActiveOnShelves(Collection<UUID> shelfIds);

    @Query("select p from ShelfProduct p where p.shelfId in :shelfIds and p.removedAt = :at")
    List<ShelfProduct> findRemovedAt(Collection<UUID> shelfIds, java.time.Instant at);

    /** Artykuł z kartoteki sklepu po ITM8 (z zerami wiodącymi albo bez). */
    @Query(value = """
            select p.itm8 from products p
            where p.store_id = :storeId and p.itm8 in (:itm8, lpad(:itm8, 13, '0'))
            limit 1""", nativeQuery = true)
    Optional<String> findCatalogItm8(UUID storeId, String itm8);
}
