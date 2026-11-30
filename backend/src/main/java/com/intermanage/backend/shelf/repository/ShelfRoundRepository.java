package com.intermanage.backend.shelf.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.shelf.entity.ShelfRound;

public interface ShelfRoundRepository extends JpaRepository<ShelfRound, UUID> {

    @Query("select r from ShelfRound r where r.storeId = :storeId order by r.createdAt desc")
    List<ShelfRound> findLatest(UUID storeId, Limit limit);

    /** Obchody czekające na kolektor: niezakończone i nieanulowane, od najstarszego. */
    @Query("""
            select r from ShelfRound r where r.collectorId = :collectorId and r.cancelledAt is null
              and r.finishedAt is null order by r.createdAt""")
    List<ShelfRound> findWaiting(UUID collectorId);

    @Query("select r from ShelfRound r where r.storeId = :storeId and r.id = :id")
    Optional<ShelfRound> findInStore(UUID storeId, UUID id);
}
