package com.intermanage.backend.leaflet.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.leaflet.entity.PromoLeafletNameCheck;

public interface PromoLeafletNameCheckRepository extends JpaRepository<PromoLeafletNameCheck, UUID> {

    List<PromoLeafletNameCheck> findByStoreIdAndEanInOrderByCheckedAtAsc(UUID storeId, Collection<String> eans);
}
