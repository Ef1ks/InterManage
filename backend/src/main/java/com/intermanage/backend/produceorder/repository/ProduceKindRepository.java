package com.intermanage.backend.produceorder.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.produceorder.entity.ProduceKind;

public interface ProduceKindRepository extends JpaRepository<ProduceKind, UUID> {

    @Query("select k from ProduceKind k where k.deletedAt is null order by lower(k.name)")
    List<ProduceKind> findActive();

    boolean existsByNameKeyAndDeletedAtIsNullAndIdNot(String nameKey, UUID id);
}
