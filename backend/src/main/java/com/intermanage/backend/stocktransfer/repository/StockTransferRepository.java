package com.intermanage.backend.stocktransfer.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.stocktransfer.entity.StockTransfer;

public interface StockTransferRepository extends JpaRepository<StockTransfer, UUID> {

    Optional<StockTransfer> findByIdAndStoreId(UUID id, UUID storeId);
}
