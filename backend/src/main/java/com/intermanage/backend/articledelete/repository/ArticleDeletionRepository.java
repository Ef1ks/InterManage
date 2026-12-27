package com.intermanage.backend.articledelete.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.articledelete.entity.ArticleDeletion;

public interface ArticleDeletionRepository extends JpaRepository<ArticleDeletion, UUID> {

    Optional<ArticleDeletion> findByIdAndStoreId(UUID id, UUID storeId);

    Optional<ArticleDeletion> findByMacroJobId(UUID macroJobId);

    /** Zlecenia bez makra, które czekają na przeniesienie stanu. */
    List<ArticleDeletion> findByStoreIdAndMacroJobIdIsNullAndFailureIsNullAndCancelledAtIsNull(UUID storeId);
}
