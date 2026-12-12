package com.intermanage.backend.basedelivery.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.basedelivery.entity.BasePortalFetch;

/** Bony z portalu, które zadanie w tle próbowało pobrać. */
public interface BasePortalFetchRepository extends JpaRepository<BasePortalFetch, UUID> {

    List<BasePortalFetch> findByStoreIdAndNumberIn(UUID storeId, Collection<String> numbers);

    /** Najstarszy bon w kolejce automatu sklepu, którego dostawa nie ma jeszcze przebiegu. */
    @Query(nativeQuery = true, value = """
            select f.* from base_delivery_portal_fetches f
            where f.store_id = :storeId and f.auto_run_at is not null and f.delivery_id is not null
              and not exists (select 1 from base_delivery_runs r where r.delivery_id = f.delivery_id)
            order by f.fetched_at, f.number
            limit 1
            for update skip locked""")
    Optional<BasePortalFetch> findNextAutoRun(UUID storeId);
}
