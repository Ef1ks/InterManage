package com.intermanage.backend.admin.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import com.intermanage.backend.admin.entity.LoginLogEntry;
import com.intermanage.backend.admin.entity.LoginResult;

public interface LoginLogRepository extends JpaRepository<LoginLogEntry, UUID>,
        JpaSpecificationExecutor<LoginLogEntry> {

    /** Adresy IP z co najmniej {@code min} nieudanymi logowaniami od {@code since}. */
    @Query("""
            select l.ip as key, count(l) as count from LoginLogEntry l
            where l.occurredAt >= :since and l.result <> com.intermanage.backend.admin.entity.LoginResult.SUCCESS
              and l.ip is not null
            group by l.ip having count(l) >= :min order by count(l) desc""")
    List<KeyCount> failuresByIp(@Param("since") Instant since, @Param("min") long min);

    /** Loginy z co najmniej {@code min} nieudanymi logowaniami (albo blokadą) od {@code since}. */
    @Query("""
            select lower(l.username) as key, count(l) as count, count(distinct l.ip) as addresses
            from LoginLogEntry l
            where l.occurredAt >= :since and l.result <> com.intermanage.backend.admin.entity.LoginResult.SUCCESS
            group by lower(l.username)
            having count(l) >= :min
               or sum(case when l.result = com.intermanage.backend.admin.entity.LoginResult.BLOCKED then 1 else 0 end) > 0
            order by count(l) desc""")
    List<LoginFailures> failuresByUsername(@Param("since") Instant since, @Param("min") long min);

    List<LoginLogEntry> findByOccurredAtGreaterThanEqualAndResultInOrderByOccurredAt(Instant since,
            Collection<LoginResult> results);

    List<LoginLogEntry> findByOccurredAtGreaterThanEqualAndResultAndUserIdInOrderByOccurredAt(Instant since,
            LoginResult result, Collection<UUID> userIds);

    /** Czy konto logowało się już z tego adresu przed {@code before}. */
    boolean existsByUserIdAndIpAndResultAndOccurredAtBefore(UUID userId, String ip, LoginResult result,
            Instant before);

    /** Czy konto w ogóle logowało się wcześniej (bez historii nie ma z czym porównać adresu). */
    boolean existsByUserIdAndResultAndOccurredAtBefore(UUID userId, LoginResult result, Instant before);

    @Modifying
    @Query("delete from LoginLogEntry l where l.occurredAt < :before")
    int deleteOlderThan(@Param("before") Instant before);
}
