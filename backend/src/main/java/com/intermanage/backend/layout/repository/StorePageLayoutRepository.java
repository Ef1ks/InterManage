package com.intermanage.backend.layout.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.layout.entity.StorePageLayout;

public interface StorePageLayoutRepository extends JpaRepository<StorePageLayout, UUID> {
}
