package com.intermanage.backend.auth.repository;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionModuleReview;

public interface PermissionModuleReviewRepository extends JpaRepository<PermissionModuleReview, PermissionCategory> {
}
