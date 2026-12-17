package com.intermanage.backend.produceorder.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.produceorder.entity.ProduceRecount;

public interface ProduceRecountRepository extends JpaRepository<ProduceRecount, UUID> {

    @Query("""
            select r from ProduceRecount r left join fetch r.countedBy
            where r.storeId = :storeId and r.countedAt >= :since
            order by r.countedAt desc
            """)
    List<ProduceRecount> findSince(UUID storeId, Instant since);
}
