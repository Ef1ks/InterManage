package com.intermanage.backend.bakery.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.bakery.entity.BakeryReturnRule;

public interface BakeryReturnRuleRepository extends JpaRepository<BakeryReturnRule, UUID> {
}
