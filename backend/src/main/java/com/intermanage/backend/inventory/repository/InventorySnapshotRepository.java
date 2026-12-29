package com.intermanage.backend.inventory.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.inventory.entity.InventorySnapshot;

public interface InventorySnapshotRepository extends JpaRepository<InventorySnapshot, UUID> {

    /** Artykuł policzony albo niepoliczony ze stanem innym niż 0; {@code counted} puste = nie ma go na żadnej liście. */
    interface Compared {
        String getCode();

        String getItm8();

        String getEan();

        String getName();

        String getNomenclature();

        /** Marka z obecnej kartoteki. */
        String getBrand();

        BigDecimal getPurchasePrice();

        BigDecimal getStock();

        BigDecimal getCounted();
    }

    /** Stany zatrzymane wcześniej na ten sam dzień (dzień zmieniono i przywrócono). */
    Optional<InventorySnapshot> findFirstByInventoryIdAndStockDateAndClosingFalseOrderByCreatedAtDesc(UUID inventoryId,
            LocalDate stockDate);

    @Modifying
    @Query(value = """
            insert into store_inventory_stocks (snapshot_id, itm8, ean, name, nomenclature, purchase_price, stock)
            select :snapshotId, itm8, ean, name, subfamily_code, purchase_price, stock
            from products where store_id = :storeId and stock is not null""", nativeQuery = true)
    int copyStocks(UUID snapshotId, UUID storeId);

    /**
     * Policzone ilości z plików wgranych w tym czasie obok stanu: zatrzymanego, a bez {@code snapshotId} z ostatniego
     * raportu kartoteki, z ręcznymi poprawkami tej inwentury. Artykuł łączy ITM8 (liczony kilkoma kodami to jeden wiersz), a pozycję bez ITM8 jej EAN.
     */
    @Query(value = """
            with stocks as (
                select itm8, ean, name, nomenclature, purchase_price, stock from store_inventory_stocks
                where snapshot_id = cast(:snapshotId as uuid)
                union all
                select itm8, ean, name, subfamily_code, purchase_price, stock from products
                where cast(:snapshotId as uuid) is null and store_id = :storeId
            ), entries as (
                select coalesce(l.itm8, ltrim(l.ean, '0')) as code, l.itm8, l.ean, l.name, l.quantity
                from collector_file_lines l join collector_files f on f.id = l.file_id
                where f.store_id = :storeId and f.kind = 'INVENTORY' and f.status = 'LOADED' and f.deleted_at is null
                  and f.loaded_at >= :from and f.loaded_at < :to
                union all
                select code, itm8, ean, name, change from store_inventory_corrections
                where inventory_id = :inventoryId and deleted_at is null
            ), counted as (
                select code, max(itm8) as itm8, max(ean) as ean, max(name) as name, sum(quantity) as quantity
                from entries group by code
            )
            select coalesce(c.code, s.itm8) as code, coalesce(c.itm8, s.itm8) as itm8, coalesce(s.ean, c.ean) as ean,
                   coalesce(s.name, c.name, '') as name, s.nomenclature as nomenclature, p.brand as brand,
                   s.purchase_price as purchasePrice, coalesce(s.stock, 0) as stock, c.quantity as counted
            from stocks s full join counted c on c.itm8 = s.itm8
            left join products p on p.store_id = :storeId and p.itm8 = coalesce(c.itm8, s.itm8)
            where c.code is not null or s.stock <> 0""", nativeQuery = true)
    List<Compared> compare(UUID storeId, UUID inventoryId, UUID snapshotId, Instant from, Instant to);
}
