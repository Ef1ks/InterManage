package com.intermanage.backend.sales.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.sales.entity.PlacedOrderImport;

public interface PlacedOrderImportRepository extends JpaRepository<PlacedOrderImport, UUID> {

    /** Ostatnio wgrany plik, także usunięty: usunięcie nie przywraca poprzedniego. */
    Optional<PlacedOrderImport> findFirstByStoreIdOrderByImportedAtDesc(UUID storeId);

    Optional<PlacedOrderImport> findByIdAndStoreId(UUID id, UUID storeId);
}
