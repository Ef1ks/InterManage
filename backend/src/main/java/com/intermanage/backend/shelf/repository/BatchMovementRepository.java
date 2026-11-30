package com.intermanage.backend.shelf.repository;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.shelf.entity.BatchMovement;

public interface BatchMovementRepository extends JpaRepository<BatchMovement, UUID> {

    interface MovementRow {
        UUID getId();

        BigDecimal getDeltaQty();

        String getReason();

        String getStatusBefore();

        String getStatusAfter();

        String getNote();

        String getUserName();

        String getCollectorName();

        UUID getRevertedId();

        Instant getCreatedAt();
    }

    @Query(value = """
            select m.id as id, m.delta_qty as deltaQty, m.reason as reason, m.status_before as statusBefore,
                   m.status_after as statusAfter, m.note as note, u.display_name as userName,
                   c.name as collectorName, m.reverted_id as revertedId, m.created_at as createdAt
            from batch_movements m
            left join users u on u.id = m.user_id
            left join store_collectors c on c.id = m.collector_id
            where m.batch_id = :batchId
            order by m.created_at desc, m.id desc""", nativeQuery = true)
    List<MovementRow> findRows(UUID batchId);

    @Query("select m from BatchMovement m where m.batchId = :batchId order by m.createdAt desc, m.id desc")
    List<BatchMovement> findOfBatch(UUID batchId);

    boolean existsByClientId(UUID clientId);
}
