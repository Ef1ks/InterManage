package com.intermanage.backend.shelf.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.shelf.entity.Shelf;

public interface ShelfRepository extends JpaRepository<Shelf, UUID> {

    @Query("""
            select s from Shelf s where s.elementId in :elementIds and s.deletedAt is null
            order by s.elementId, s.position""")
    List<Shelf> findActive(Collection<UUID> elementIds);

    @Query("select s from Shelf s where s.elementId in :elementIds and s.deletedAt = :at")
    List<Shelf> findDeletedAt(Collection<UUID> elementIds, Instant at);
}
