package com.intermanage.backend.sales.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.sales.entity.DepartmentGrowthNote;

public interface DepartmentGrowthNoteRepository extends JpaRepository<DepartmentGrowthNote, UUID> {

    List<DepartmentGrowthNote> findByStoreIdAndFactsHashIn(UUID storeId, Collection<String> factsHashes);
}
