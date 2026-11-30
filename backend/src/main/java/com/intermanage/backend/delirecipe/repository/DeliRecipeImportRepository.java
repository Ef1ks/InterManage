package com.intermanage.backend.delirecipe.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.delirecipe.entity.DeliRecipeImport;

public interface DeliRecipeImportRepository extends JpaRepository<DeliRecipeImport, UUID> {
}
