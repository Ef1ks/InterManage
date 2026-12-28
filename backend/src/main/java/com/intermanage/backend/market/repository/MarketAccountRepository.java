package com.intermanage.backend.market.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.market.entity.MarketAccount;

public interface MarketAccountRepository extends JpaRepository<MarketAccount, UUID> {
}
