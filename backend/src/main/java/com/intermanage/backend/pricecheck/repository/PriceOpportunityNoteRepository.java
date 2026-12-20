package com.intermanage.backend.pricecheck.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.pricecheck.entity.PriceOpportunityNote;

public interface PriceOpportunityNoteRepository extends JpaRepository<PriceOpportunityNote, UUID> {

    List<PriceOpportunityNote> findByStoreIdAndFactsHashIn(UUID storeId, Collection<String> factsHashes);
}
