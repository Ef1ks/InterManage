package com.intermanage.backend.product.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.product.entity.OwnProductPhoto;

public interface OwnProductPhotoRepository extends JpaRepository<OwnProductPhoto, UUID> {

    /** Opis obowiązującego zdjęcia bez treści pliku. */
    interface Summary {
        UUID getId();

        String getCode();

        String getStorageKey();
    }

    /** Obowiązujące zdjęcia kodów: wspólne i (gdy podano sklep) jego własne dla kodów sklepowych. */
    @Query("""
            select p.id as id, p.code as code, p.storageKey as storageKey from OwnProductPhoto p
            where p.code in :codes and p.removedAt is null and (p.storeId is null or p.storeId = :storeId)""")
    List<Summary> findCurrent(Collection<String> codes, UUID storeId);

    @Query("""
            select p from OwnProductPhoto p
            where p.code = :code and p.removedAt is null and p.storeId is not distinct from :storeId""")
    Optional<OwnProductPhoto> findCurrent(String code, UUID storeId);

    @Query("select p from OwnProductPhoto p where p.id = :id and (p.storeId is null or p.storeId = :storeId)")
    Optional<OwnProductPhoto> findVisible(UUID id, UUID storeId);
}
