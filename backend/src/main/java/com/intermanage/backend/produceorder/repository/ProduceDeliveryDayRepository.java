package com.intermanage.backend.produceorder.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.produceorder.entity.ProduceDeliveryDay;

public interface ProduceDeliveryDayRepository extends JpaRepository<ProduceDeliveryDay, UUID> {

    List<ProduceDeliveryDay> findByStoreIdAndDayGreaterThanEqualAndDeletedAtIsNullOrderByDay(UUID storeId, LocalDate from);

    boolean existsByStoreIdAndDayAndDeletedAtIsNull(UUID storeId, LocalDate day);

    Optional<ProduceDeliveryDay> findByIdAndStoreId(UUID id, UUID storeId);
}
