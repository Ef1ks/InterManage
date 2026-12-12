package com.intermanage.backend.basedelivery.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.basedelivery.entity.BaseDeliveryRun;

public interface BaseDeliveryRunRepository extends JpaRepository<BaseDeliveryRun, UUID> {

    Optional<BaseDeliveryRun> findFirstByStoreIdAndDeliveryIdOrderByStartedAtDesc(UUID storeId, UUID deliveryId);

    boolean existsByDeliveryId(UUID deliveryId);

    Optional<BaseDeliveryRun> findByJobId(UUID jobId);

    /** Czy w sklepie trwa jakiś przebieg (kolejka automatu czeka na jego koniec). */
    boolean existsByStoreIdAndStatus(UUID storeId, BaseDeliveryRun.Status status);

    /** Trwające przebiegi sklepu na danym etapie (czekające na pliki z kolejki agenta). */
    List<BaseDeliveryRun> findByStoreIdAndStatusAndStage(UUID storeId, BaseDeliveryRun.Status status,
            BaseDeliveryRun.Stage stage);

    /** Przebiegi bonu, które stanęły (różnice, błąd): zakończenie z okna przez człowieka je domyka. */
    @Query("""
            select r from BaseDeliveryRun r
            where r.storeId = :storeId and r.bonNumber = :bonNumber
              and r.status in (com.intermanage.backend.basedelivery.entity.BaseDeliveryRun.Status.STOPPED,
                               com.intermanage.backend.basedelivery.entity.BaseDeliveryRun.Status.FAILED)""")
    List<BaseDeliveryRun> findStuck(UUID storeId, String bonNumber);
}
