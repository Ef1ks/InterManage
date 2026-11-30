package com.intermanage.backend.delirecipe.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.delirecipe.entity.DeliRecipeLink;

public interface DeliRecipeLinkRepository extends JpaRepository<DeliRecipeLink, UUID> {

    @Query("""
            select l from DeliRecipeLink l join fetch l.product
            where l.storeId = :storeId and l.deletedAt is null""")
    List<DeliRecipeLink> findActive(UUID storeId);

    @Query("""
            select l from DeliRecipeLink l
            where l.storeId = :storeId and l.nameKey = :nameKey and l.deletedAt is null""")
    Optional<DeliRecipeLink> findActive(UUID storeId, String nameKey);

    @Query("select l from DeliRecipeLink l join fetch l.product where l.id = :id and l.storeId = :storeId")
    Optional<DeliRecipeLink> findInStore(UUID id, UUID storeId);
}
