package com.intermanage.backend.admin.repository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.intermanage.backend.admin.entity.RequestLogEntry;

public interface RequestLogRepository extends JpaRepository<RequestLogEntry, UUID>,
        JpaSpecificationExecutor<RequestLogEntry> {

    /** Adresy IP z co najmniej {@code min} odpowiedziami o podanych statusach od {@code since}. */
    @Query("""
            select r.ip as key, count(r) as count from RequestLogEntry r
            where r.occurredAt >= :since and r.status in :statuses and r.ip is not null
            group by r.ip having count(r) >= :min order by count(r) desc""")
    List<KeyCount> countByIpWithStatus(@Param("since") Instant since, @Param("statuses") List<Integer> statuses,
            @Param("min") long min);

    long countByOccurredAtGreaterThanEqualAndStatusGreaterThanEqual(Instant since, int status);

    long countByOccurredAtGreaterThanEqualAndDurationMsGreaterThanEqual(Instant since, int durationMs);

    @Modifying
    @Query("delete from RequestLogEntry r where r.occurredAt < :before")
    int deleteOlderThan(@Param("before") Instant before);
}
