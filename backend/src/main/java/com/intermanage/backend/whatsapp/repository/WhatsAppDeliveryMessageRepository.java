package com.intermanage.backend.whatsapp.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.whatsapp.entity.WhatsAppDeliveryMessage;

public interface WhatsAppDeliveryMessageRepository extends JpaRepository<WhatsAppDeliveryMessage, UUID> {

    @Query("""
            select m from WhatsAppDeliveryMessage m
            where m.sentAt is null and m.failedAt is null and m.nextAttemptAt <= :now
            order by m.createdAt, m.id""")
    List<WhatsAppDeliveryMessage> findDue(Instant now, Pageable page);

    @Query("""
            select count(m) from WhatsAppDeliveryMessage m
            where m.storeId = :storeId and m.sentAt is null and m.failedAt is null""")
    long countWaiting(UUID storeId);

    Optional<WhatsAppDeliveryMessage> findFirstByStoreIdOrderByCreatedAtDesc(UUID storeId);
}
