package com.intermanage.backend.shelf.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.shelf.entity.ShelfCollectorAction;

public interface ShelfCollectorActionRepository extends JpaRepository<ShelfCollectorAction, UUID> {
}
