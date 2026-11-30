package com.intermanage.backend.shelf.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.shelf.entity.AlertRule;

public interface AlertRuleRepository extends JpaRepository<AlertRule, UUID> {

    @Query("select r from AlertRule r where r.storeId = :storeId and r.deletedAt is null order by r.code, r.itm8")
    List<AlertRule> findActive(UUID storeId);

    @Query("select r from AlertRule r where r.storeId = :storeId and r.deletedAt is null and r.code = :code")
    Optional<AlertRule> findActiveByCode(UUID storeId, String code);

    @Query("select r from AlertRule r where r.storeId = :storeId and r.deletedAt is null and r.itm8 = :itm8")
    Optional<AlertRule> findActiveByItm8(UUID storeId, String itm8);

    @Query("select r from AlertRule r where r.storeId = :storeId and r.id = :id")
    Optional<AlertRule> findInStore(UUID storeId, UUID id);
}
