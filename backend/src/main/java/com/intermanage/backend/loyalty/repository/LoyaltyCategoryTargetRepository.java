package com.intermanage.backend.loyalty.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.loyalty.entity.LoyaltyCategoryTarget;

public interface LoyaltyCategoryTargetRepository
        extends JpaRepository<LoyaltyCategoryTarget, LoyaltyCategoryTarget.Key> {

    @Query("select t from LoyaltyCategoryTarget t where t.id.storeId = :storeId")
    List<LoyaltyCategoryTarget> findByStore(UUID storeId);
}
