package com.intermanage.backend.collector.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.collector.entity.CollectorLog;

public interface CollectorLogRepository extends JpaRepository<CollectorLog, UUID> {

    /** Wysyłka dziennika bez treści (do listy). */
    interface Entry {
        UUID getId();

        String getProgramVersion();

        int getSizeBytes();

        Instant getUploadedAt();
    }

    @Query("""
            select l.id as id, l.programVersion as programVersion, l.sizeBytes as sizeBytes, l.uploadedAt as uploadedAt
            from CollectorLog l where l.collector.id = :collectorId and l.store.id = :storeId
            order by l.uploadedAt desc""")
    List<Entry> findEntries(UUID storeId, UUID collectorId, Limit limit);

    @Query("select l from CollectorLog l where l.id = :id and l.collector.id = :collectorId and l.store.id = :storeId")
    Optional<CollectorLog> findInStore(UUID storeId, UUID collectorId, UUID id);
}
