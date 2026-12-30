package com.intermanage.backend.staff.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.staff.entity.StaffTree;

public interface StaffTreeRepository extends JpaRepository<StaffTree, UUID> {

    @Query("select t from StaffTree t where t.store.id = :storeId and t.replacedAt is null")
    Optional<StaffTree> findCurrent(UUID storeId);
}
