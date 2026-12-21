package com.intermanage.backend.portal.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.portal.entity.PortalTask;
import com.intermanage.backend.portal.entity.PortalTaskKind;
import com.intermanage.backend.portal.entity.PortalTaskStatus;

public interface PortalTaskRepository extends JpaRepository<PortalTask, UUID> {

    @Query(value = "select 1 from (select pg_advisory_xact_lock(hashtextextended(:key, 0))) l", nativeQuery = true)
    int lock(String key);

    List<PortalTask> findByStoreIdAndStatusIn(UUID storeId, Collection<PortalTaskStatus> statuses);

    List<PortalTask> findByStatusIn(Collection<PortalTaskStatus> statuses);

    /** Najstarsze czekające sprawdzenie sklepu, którego godzina już minęła. */
    Optional<PortalTask> findFirstByStoreIdAndStatusAndDueAtLessThanEqualOrderByDueAtAsc(UUID storeId,
            PortalTaskStatus status, Instant now);

    boolean existsByStoreIdAndKindAndStatusIn(UUID storeId, PortalTaskKind kind,
            Collection<PortalTaskStatus> statuses);

    boolean existsByStoreIdAndKindAndCreatedAtGreaterThanEqual(UUID storeId, PortalTaskKind kind, Instant from);

    boolean existsByKindAndCreatedAtGreaterThanEqual(PortalTaskKind kind, Instant from);

    boolean existsByKindAndStatusIn(PortalTaskKind kind, Collection<PortalTaskStatus> statuses);

    Optional<PortalTask> findFirstByKindOrderByCreatedAtDesc(PortalTaskKind kind);

    List<PortalTask> findByStoreIdOrderByCreatedAtDesc(UUID storeId, Limit limit);
}
