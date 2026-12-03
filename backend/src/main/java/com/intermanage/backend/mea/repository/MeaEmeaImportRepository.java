package com.intermanage.backend.mea.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.mea.entity.MeaEmeaImport;

public interface MeaEmeaImportRepository extends JpaRepository<MeaEmeaImport, UUID> {

    Optional<MeaEmeaImport> findByIdAndStoreId(UUID id, UUID storeId);

    /** Wczytania historii z eMEA w sklepie, od najnowszego. */
    @EntityGraph(attributePaths = "importedBy")
    List<MeaEmeaImport> findByStoreIdOrderByImportedAtDesc(UUID storeId);
}
