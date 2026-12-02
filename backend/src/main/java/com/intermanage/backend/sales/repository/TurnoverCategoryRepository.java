package com.intermanage.backend.sales.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.sales.entity.TurnoverCategory;

public interface TurnoverCategoryRepository extends JpaRepository<TurnoverCategory, UUID> {

    /** Kategorie bez znacznika, w kolejności dodania. */
    @Query("select c from TurnoverCategory c where c.deletedAt is null order by c.createdAt, c.id")
    List<TurnoverCategory> findActive();

    /** Czy inna aktywna kategoria ma już tę nazwę (bez względu na wielkość liter). */
    @Query("""
            select count(c) > 0 from TurnoverCategory c where c.deletedAt is null
            and lower(c.name) = lower(:name) and (:exceptId is null or c.id <> :exceptId)""")
    boolean existsActiveName(String name, UUID exceptId);
}
