package com.intermanage.backend.staff.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.staff.entity.StaffTreeOffer;

public interface StaffTreeOfferRepository extends JpaRepository<StaffTreeOffer, UUID> {

    String PENDING = "o.acceptedAt is null and o.rejectedAt is null and o.cancelledAt is null";

    /** Oczekujące propozycje do sklepu albo od niego, od najnowszej. */
    @Query("select o from StaffTreeOffer o join fetch o.fromStore join fetch o.toStore left join fetch o.createdBy"
            + " where (o.toStore.id = :storeId or o.fromStore.id = :storeId) and " + PENDING
            + " order by o.createdAt desc")
    List<StaffTreeOffer> findPending(UUID storeId);

    @Query("select o from StaffTreeOffer o where o.fromStore.id = :fromStoreId and o.toStore.id = :toStoreId and "
            + PENDING)
    Optional<StaffTreeOffer> findPending(UUID fromStoreId, UUID toStoreId);

    @Query("select count(o) from StaffTreeOffer o where o.toStore.id = :storeId and " + PENDING)
    int countPendingTo(UUID storeId);
}
