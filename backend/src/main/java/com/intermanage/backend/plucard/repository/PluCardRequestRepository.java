package com.intermanage.backend.plucard.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.plucard.entity.PluCardRequest;

public interface PluCardRequestRepository extends JpaRepository<PluCardRequest, UUID> {

    Optional<PluCardRequest> findByIdAndStoreId(UUID id, UUID storeId);

    List<PluCardRequest> findByStoreIdOrderByCreatedAtDesc(UUID storeId, Limit limit);

    Optional<PluCardRequest> findByMacroJobId(UUID macroJobId);
}
