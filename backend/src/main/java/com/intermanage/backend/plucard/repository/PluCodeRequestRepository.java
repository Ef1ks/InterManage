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

    List<PluCodeRequest> findByMacroJobIdOrderByCreatedAtAscIdAsc(UUID macroJobId);

    /** Grupy zleceń, w których coś czekało na te kody 24 (też anulowane: reszta grupy może już ruszyć). */
    @Query("select distinct r.batchId from PluCodeRequest r where r.codeLinkId in :linkIds")
    List<UUID> findBatchIdsByLinks(Collection<UUID> linkIds);

    /** Zlecenia grup bez makra Karty PLU, które na nie czekają (bez anulowanych i nieudanych). */
    @Query("""
            select r from PluCodeRequest r
            where r.batchId in :batchIds and r.cancelledAt is null and r.macroJobId is null and r.failure is null
              and r.doneAt is null
            order by r.createdAt, r.id""")
    List<PluCodeRequest> findUnsent(Collection<UUID> batchIds);

    /** Nieanulowane zlecenia artykułu, od najnowszego. */
    @Query("""
            select r from PluCodeRequest r
            where r.storeId = :storeId and r.itm8 = :itm8 and r.cancelledAt is null
            order by r.createdAt desc""")
    List<PluCodeRequest> findActiveByItm8(UUID storeId, String itm8);

    /** Nieanulowane zlecenia tych artykułów, od najnowszego. */
    @Query("""
            select r from PluCodeRequest r
            where r.storeId = :storeId and r.itm8 in :itm8s and r.cancelledAt is null
            order by r.createdAt desc""")
    List<PluCodeRequest> findActiveByItm8s(UUID storeId, Collection<String> itm8s);

    /** Najnowsze zlecenia z propozycji asystenta (też anulowane: kafelek pokazuje „Przywróć”). */
    @Query("""
            select r from PluCodeRequest r
            where r.storeId = :storeId and r.proposalId in :proposalIds
            order by r.createdAt desc""")
    List<PluCodeRequest> findByProposals(UUID storeId, Collection<UUID> proposalIds);
}
