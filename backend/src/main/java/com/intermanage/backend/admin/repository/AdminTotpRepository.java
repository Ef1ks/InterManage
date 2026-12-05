package com.intermanage.backend.admin.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.admin.entity.AdminTotp;

public interface AdminTotpRepository extends JpaRepository<AdminTotp, UUID> {

    Optional<AdminTotp> findByUserIdAndRevokedAtIsNull(UUID userId);
}
