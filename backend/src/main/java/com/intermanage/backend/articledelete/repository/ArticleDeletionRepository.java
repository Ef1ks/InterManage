package com.intermanage.backend.articledelete.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.articledelete.entity.ArticleDeletion;

public interface ArticleDeletionRepository extends JpaRepository<ArticleDeletion, UUID> {

    Optional<ArticleDeletion> findByIdAndStoreId(UUID id, UUID storeId);

    Optional<ArticleDeletion> findByMacroJobId(UUID macroJobId);
}
