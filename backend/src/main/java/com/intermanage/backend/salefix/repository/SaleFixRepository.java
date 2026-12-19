package com.intermanage.backend.salefix.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.salefix.entity.SaleFix;

public interface SaleFixRepository extends JpaRepository<SaleFix, UUID> {

    Optional<SaleFix> findByIdAndStoreId(UUID id, UUID storeId);

    Optional<SaleFix> findByMacroJobId(UUID macroJobId);
}
