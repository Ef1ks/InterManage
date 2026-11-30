package com.intermanage.backend.butcher.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.butcher.entity.ButcherCard;

public interface ButcherCardRepository extends JpaRepository<ButcherCard, UUID> {

    @Query("""
            select c from ButcherCard c
            where c.storeId = :storeId and c.deletedAt is null and c.productionDate between :from and :to
            order by c.productionDate desc, c.createdAt desc""")
    List<ButcherCard> findInPeriod(UUID storeId, LocalDate from, LocalDate to);

    Optional<ButcherCard> findByIdAndStoreId(UUID id, UUID storeId);
}
