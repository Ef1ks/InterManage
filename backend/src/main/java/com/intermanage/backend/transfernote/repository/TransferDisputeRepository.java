package com.intermanage.backend.transfernote.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.transfernote.entity.TransferDispute;

public interface TransferDisputeRepository extends JpaRepository<TransferDispute, UUID> {

    /** Spory podanych MM, od najstarszego (też zakończone). */
    @Query("""
            select d from TransferDispute d join fetch d.createdBy left join fetch d.resolvedBy
            where d.noteId in :noteIds or d.documentId in :documentIds
            order by d.createdAt""")
    List<TransferDispute> findOf(Collection<UUID> noteIds, Collection<UUID> documentIds);
}
