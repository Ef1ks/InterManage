package com.intermanage.backend.offer.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.offer.entity.OfferOrderLine;

public interface OfferOrderLineRepository extends JpaRepository<OfferOrderLine, Long> {

    List<OfferOrderLine> findByOrderIdOrderByPosition(UUID orderId);
}
