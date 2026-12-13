package com.intermanage.backend.offer.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.offer.entity.SupplierOfferLine;

public interface SupplierOfferLineRepository extends JpaRepository<SupplierOfferLine, Long> {

    List<SupplierOfferLine> findByOfferIdOrderByPosition(UUID offerId);
}
