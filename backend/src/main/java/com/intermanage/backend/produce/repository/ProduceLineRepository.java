package com.intermanage.backend.produce.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.produce.entity.ProduceLine;

public interface ProduceLineRepository extends JpaRepository<ProduceLine, UUID> {

    @Query("""
            select l from ProduceLine l join fetch l.batch b left join fetch l.changedBy
            where b.id in :batchIds
            order by b.createdAt desc, l.lineNo""")
    List<ProduceLine> findByBatches(Collection<UUID> batchIds);

    @Query("""
            select l from ProduceLine l join fetch l.batch b
            where b.storeId = :storeId and l.id in :ids""")
    List<ProduceLine> findInStore(UUID storeId, Collection<UUID> ids);

    /**
     * Pozycje sklepu tych artykułów (ITM8 albo EAN, nowe artykuły nie mają ITM8) jeszcze bez zmienionej ceny i bez
     * nowszej dostawy, z dostaw od {@code since}.
     */
    @Query("""
            select l from ProduceLine l join fetch l.batch b
            where b.storeId = :storeId and b.createdAt >= :since and (l.itm8 in :itm8s or l.ean in :eans)
            and l.changedAt is null and l.supersededAt is null""")
    List<ProduceLine> findOpen(UUID storeId, Collection<String> itm8s, Collection<String> eans,
            java.time.Instant since);
}
