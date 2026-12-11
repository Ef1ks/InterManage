package com.intermanage.backend.portal.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.portal.entity.PortalAccount;

public interface PortalAccountRepository extends JpaRepository<PortalAccount, UUID> {

    List<PortalAccount> findByEnabledTrue();
}
