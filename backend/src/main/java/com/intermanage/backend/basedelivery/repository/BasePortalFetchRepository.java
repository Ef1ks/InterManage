package com.intermanage.backend.basedelivery.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.basedelivery.entity.BasePortalFetch;

/** Bony z portalu, które zadanie w tle próbowało pobrać. */
public interface BasePortalFetchRepository extends JpaRepository<BasePortalFetch, UUID> {

    List<BasePortalFetch> findByStoreIdAndNumberIn(UUID storeId, Collection<String> numbers);
}
