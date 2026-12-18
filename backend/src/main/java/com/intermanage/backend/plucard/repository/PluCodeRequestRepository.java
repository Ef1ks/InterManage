package com.intermanage.backend.plucard.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.plucard.entity.PluCodeRequest;

public interface PluCodeRequestRepository extends JpaRepository<PluCodeRequest, UUID> {

    Optional<PluCodeRequest> findByIdAndStoreId(UUID id, UUID storeId);

    Optional<PluCodeRequest> findByMacroJobId(UUID macroJobId);

    /** Zlecenia czekające na dopięcie tych kodów 24 (bez anulowanych, bez makra Karty PLU). */
    @Query("""
            select r from PluCodeRequest r
            where r.codeLinkId in :linkIds and r.cancelledAt is null and r.macroJobId is null""")
    List<PluCodeRequest> findWaitingForLinks(Collection<UUID> linkIds);

    /** Nieanulowane zlecenia artykułu, od najnowszego. */
    @Query("""
            select r from PluCodeRequest r
            where r.storeId = :storeId and r.itm8 = :itm8 and r.cancelledAt is null
            order by r.createdAt desc""")
    List<PluCodeRequest> findActiveByItm8(UUID storeId, String itm8);

    /** Najnowsze zlecenia z propozycji asystenta (też anulowane: kafelek pokazuje „Przywróć”). */
    @Query("""
            select r from PluCodeRequest r
            where r.storeId = :storeId and r.proposalId in :proposalIds
            order by r.createdAt desc""")
    List<PluCodeRequest> findByProposals(UUID storeId, Collection<UUID> proposalIds);
}
