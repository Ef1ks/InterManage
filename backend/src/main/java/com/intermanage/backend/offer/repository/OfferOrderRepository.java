package com.intermanage.backend.offer.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.offer.entity.OfferOrder;

public interface OfferOrderRepository extends JpaRepository<OfferOrder, UUID> {

    List<OfferOrder> findByStoreIdAndDeletedAtIsNullOrderByOrderedAtDesc(UUID storeId, Limit limit);

    Optional<OfferOrder> findByIdAndStoreId(UUID id, UUID storeId);
}
