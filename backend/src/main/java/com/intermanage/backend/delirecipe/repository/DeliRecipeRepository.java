package com.intermanage.backend.delirecipe.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.delirecipe.entity.DeliRecipe;

public interface DeliRecipeRepository extends JpaRepository<DeliRecipe, UUID> {

    @Query("select r from DeliRecipe r where r.storeId = :storeId and r.deletedAt is null order by r.name")
    List<DeliRecipe> findActive(UUID storeId);

    Optional<DeliRecipe> findByIdAndStoreId(UUID id, UUID storeId);

    @Query("""
            select count(r) > 0 from DeliRecipe r
            where r.storeId = :storeId and r.nameKey = :nameKey and r.deletedAt is null and r.id <> :exceptId""")
    boolean existsActiveName(UUID storeId, String nameKey, UUID exceptId);
}
