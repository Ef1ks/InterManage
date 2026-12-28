package com.intermanage.backend.collector.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.collector.entity.CollectorFileLine;

public interface CollectorFileLineRepository extends JpaRepository<CollectorFileLine, UUID> {

    /** Artykuł z plików jednej inwentury; {@code code}: EAN bez zer wiodących. */
    interface Counted {
        String getCode();

        String getEan();

        String getItm8();

        String getName();

        BigDecimal getQuantity();
    }

    interface CountedPart {
        String getCode();

        UUID getFileId();

        BigDecimal getQuantity();
    }

    /** Artykuły z inwentaryzacji wgranych w tym czasie, zsumowane po EAN-ie bez zer wiodących. */
    @Query(value = """
            select ltrim(l.ean, '0') as code, max(l.ean) as ean, max(l.itm8) as itm8, max(l.name) as name,
                   sum(l.quantity) as quantity
            from collector_file_lines l join collector_files f on f.id = l.file_id
            where f.store_id = :storeId and f.kind = 'INVENTORY' and f.status = 'LOADED' and f.deleted_at is null
              and f.loaded_at >= :from and f.loaded_at < :to
              and (lower(l.name) like :text or l.ean like :text or l.itm8 like :text)
            group by ltrim(l.ean, '0')
            order by max(l.name), ltrim(l.ean, '0')""", countQuery = """
            select count(distinct ltrim(l.ean, '0'))
            from collector_file_lines l join collector_files f on f.id = l.file_id
            where f.store_id = :storeId and f.kind = 'INVENTORY' and f.status = 'LOADED' and f.deleted_at is null
              and f.loaded_at >= :from and f.loaded_at < :to
              and (lower(l.name) like :text or l.ean like :text or l.itm8 like :text)""", nativeQuery = true)
    Page<Counted> countInventory(UUID storeId, Instant from, Instant to, String text, Pageable pageable);

    /** Ile tych artykułów jest w każdym pliku, od najwcześniej wgranego. */
    @Query(value = """
            select ltrim(l.ean, '0') as code, l.file_id as fileId, sum(l.quantity) as quantity
            from collector_file_lines l join collector_files f on f.id = l.file_id
            where f.store_id = :storeId and f.kind = 'INVENTORY' and f.status = 'LOADED' and f.deleted_at is null
              and f.loaded_at >= :from and f.loaded_at < :to and ltrim(l.ean, '0') in (:codes)
            group by ltrim(l.ean, '0'), l.file_id, f.loaded_at
            order by f.loaded_at""", nativeQuery = true)
    List<CountedPart> findInventoryParts(UUID storeId, Instant from, Instant to, Collection<String> codes);
}
