package com.intermanage.backend.collector.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.collector.entity.CollectorFileLine;

public interface CollectorFileLineRepository extends JpaRepository<CollectorFileLine, UUID> {

    interface CountedPart {
        String getCode();

        UUID getFileId();

        BigDecimal getQuantity();
    }

    /**
     * Ile tych artykułów jest w każdym pliku, od najwcześniej wgranego; {@code code}: ITM8, a bez niego EAN bez zer
     * wiodących.
     */
    @Query(value = """
            select coalesce(l.itm8, ltrim(l.ean, '0')) as code, l.file_id as fileId, sum(l.quantity) as quantity
            from collector_file_lines l join collector_files f on f.id = l.file_id
            where f.store_id = :storeId and f.kind = 'INVENTORY' and f.status = 'LOADED' and f.deleted_at is null
              and f.loaded_at >= :from and f.loaded_at < :to and coalesce(l.itm8, ltrim(l.ean, '0')) in (:codes)
            group by coalesce(l.itm8, ltrim(l.ean, '0')), l.file_id, f.loaded_at
            order by f.loaded_at""", nativeQuery = true)
    List<CountedPart> findInventoryParts(UUID storeId, Instant from, Instant to, Collection<String> codes);
}
