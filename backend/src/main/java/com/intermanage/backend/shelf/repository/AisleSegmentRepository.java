package com.intermanage.backend.shelf.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.shelf.entity.AisleSegment;

public interface AisleSegmentRepository extends JpaRepository<AisleSegment, UUID> {

    @Query("select s from AisleSegment s where s.storeId = :storeId and s.deletedAt is null order by s.position")
    List<AisleSegment> findActive(UUID storeId);

    @Query("select s from AisleSegment s where s.storeId = :storeId and s.deletedAt = :at")
    List<AisleSegment> findDeletedAt(UUID storeId, Instant at);
}
