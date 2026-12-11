package com.intermanage.backend.auth.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.auth.entity.TwoFactorMethod;
import com.intermanage.backend.auth.entity.UserTwoFactor;

public interface UserTwoFactorRepository extends JpaRepository<UserTwoFactor, UUID> {

    /** Obowiązująca weryfikacja konta (potwierdzona, bez znacznika). */
    @Query("select t from UserTwoFactor t where t.userId = :userId and t.revokedAt is null and t.confirmedAt is not null")
    Optional<UserTwoFactor> findActive(UUID userId);

    /** Obowiązujące weryfikacje wszystkich kont (lista Użytkowników). */
    @Query("select t from UserTwoFactor t where t.revokedAt is null and t.confirmedAt is not null")
    List<UserTwoFactor> findAllActive();

    /** Włączanie w toku (jeszcze bez potwierdzenia kodem). */
    @Query("""
            select t from UserTwoFactor t
            where t.userId = :userId and t.method = :method and t.revokedAt is null and t.confirmedAt is null
            order by t.createdAt desc""")
    List<UserTwoFactor> findPending(UUID userId, TwoFactorMethod method);

    @Query("select t from UserTwoFactor t where t.userId = :userId and t.revokedAt is null")
    List<UserTwoFactor> findOpen(UUID userId);
}
