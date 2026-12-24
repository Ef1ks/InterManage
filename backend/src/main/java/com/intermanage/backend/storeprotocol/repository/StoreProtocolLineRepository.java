package com.intermanage.backend.storeprotocol.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.storeprotocol.entity.StoreProtocolLine;

public interface StoreProtocolLineRepository extends JpaRepository<StoreProtocolLine, UUID> {

    List<StoreProtocolLine> findByProtocolIdOrderByPosition(UUID protocolId);

    List<StoreProtocolLine> findByProtocolIdIn(Collection<UUID> protocolIds);
}
