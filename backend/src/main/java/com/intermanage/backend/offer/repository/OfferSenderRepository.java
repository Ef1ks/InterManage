package com.intermanage.backend.offer.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.offer.entity.OfferSender;

public interface OfferSenderRepository extends JpaRepository<OfferSender, UUID> {

    List<OfferSender> findByDeletedAtIsNullOrderByName();

    boolean existsByAddressAndDeletedAtIsNull(String address);
}
