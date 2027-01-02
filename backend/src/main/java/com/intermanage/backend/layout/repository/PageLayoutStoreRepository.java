package com.intermanage.backend.layout.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.layout.entity.PageLayoutStore;

public interface PageLayoutStoreRepository extends JpaRepository<PageLayoutStore, UUID> {

    @EntityGraph(attributePaths = "store")
    List<PageLayoutStore> findByLayoutIdIn(Collection<UUID> layoutIds);
}
