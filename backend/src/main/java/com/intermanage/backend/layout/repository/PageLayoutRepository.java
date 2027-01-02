package com.intermanage.backend.layout.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.layout.entity.PageLayout;

public interface PageLayoutRepository extends JpaRepository<PageLayout, UUID> {

    /** Od tej wersji zaczyna sklep, który nie ma jeszcze własnej. */
    Optional<PageLayout> findFirstByAllStoresTrueAndUndoneAtIsNullOrderByCreatedAtDesc();

    @EntityGraph(attributePaths = "createdBy")
    List<PageLayout> findAllByOrderByCreatedAtDesc(Limit limit);
}
