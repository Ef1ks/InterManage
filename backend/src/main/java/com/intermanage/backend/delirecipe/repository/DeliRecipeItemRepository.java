package com.intermanage.backend.delirecipe.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.delirecipe.entity.DeliRecipeItem;

public interface DeliRecipeItemRepository extends JpaRepository<DeliRecipeItem, UUID> {

    @Query("""
            select i from DeliRecipeItem i
            where i.recipeId in :recipeIds and i.removedAt is null
            order by i.recipeId, i.position""")
    List<DeliRecipeItem> findActive(Collection<UUID> recipeIds);
}
