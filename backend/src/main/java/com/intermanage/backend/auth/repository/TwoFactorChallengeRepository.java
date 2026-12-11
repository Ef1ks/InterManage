package com.intermanage.backend.auth.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.auth.entity.TwoFactorChallenge;
import com.intermanage.backend.auth.entity.TwoFactorPurpose;

public interface TwoFactorChallengeRepository extends JpaRepository<TwoFactorChallenge, UUID> {

    Optional<TwoFactorChallenge> findByTokenHash(String tokenHash);

    /** Otwarte kroki konta danego rodzaju, od najnowszego (potwierdzenie maila przy włączaniu). */
    @Query("""
            select c from TwoFactorChallenge c
            where c.userId = :userId and c.purpose = :purpose and c.completedAt is null
            order by c.createdAt desc""")
    List<TwoFactorChallenge> findOpen(UUID userId, TwoFactorPurpose purpose);
}
