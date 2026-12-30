package com.intermanage.backend.transfernote.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.transfernote.entity.TransferDismissal;

public interface TransferDismissalRepository extends JpaRepository<TransferDismissal, UUID> {

    @Query("""
            select d from TransferDismissal d join fetch d.createdBy
            where d.removedAt is null and (d.noteId in :noteIds or d.documentId in :documentIds)""")
    List<TransferDismissal> findActive(Collection<UUID> noteIds, Collection<UUID> documentIds);
}
