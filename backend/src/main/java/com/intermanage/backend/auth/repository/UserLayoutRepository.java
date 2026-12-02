package com.intermanage.backend.auth.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.auth.entity.UserLayout;

public interface UserLayoutRepository extends JpaRepository<UserLayout, UUID> {

    @Query("select l from UserLayout l where l.user.id = :userId and l.layoutKey = :key")
    Optional<UserLayout> findOfUser(UUID userId, String key);
}
