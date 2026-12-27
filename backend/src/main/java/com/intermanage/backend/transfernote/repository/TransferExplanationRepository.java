package com.intermanage.backend.transfernote.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.transfernote.entity.TransferExplanation;

public interface TransferExplanationRepository extends JpaRepository<TransferExplanation, UUID> {

    @Query("""
            select e from TransferExplanation e join fetch e.createdBy
            where e.removedAt is null and (e.noteId in :noteIds or e.documentId in :documentIds)
            order by e.createdAt""")
    List<TransferExplanation> findActive(Collection<UUID> noteIds, Collection<UUID> documentIds);
}
