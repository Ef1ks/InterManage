package com.intermanage.backend.storeprotocol.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.store.entity.ProtocolKind;
import com.intermanage.backend.storeprotocol.entity.StoreProtocol;

public interface StoreProtocolRepository extends JpaRepository<StoreProtocol, UUID> {

    Optional<StoreProtocol> findByIdAndStoreId(UUID id, UUID storeId);

    /** Protokoły z propozycji asystenta, od najnowszego (też anulowane). */
    List<StoreProtocol> findByStoreIdAndProposalIdInOrderByCreatedAtDescIdDesc(UUID storeId,
            Collection<UUID> proposalIds);

    List<StoreProtocol> findByStoreIdAndKindAndCancelledAtIsNullAndCreatedAtAfterOrderByCreatedAtDesc(UUID storeId,
            ProtocolKind kind, Instant after);
}
