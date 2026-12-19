package com.intermanage.backend.promotion.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.promotion.entity.PromotionRequest;

public interface PromotionRequestRepository extends JpaRepository<PromotionRequest, UUID> {

    Optional<PromotionRequest> findByIdAndStoreId(UUID id, UUID storeId);

    Optional<PromotionRequest> findByMacroJobId(UUID macroJobId);
}
