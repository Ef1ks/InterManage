package com.intermanage.backend.transfernote.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.transfernote.entity.TransferDismissedDocument;

public interface TransferDismissedDocumentRepository extends JpaRepository<TransferDismissedDocument, UUID> {

    @Query("""
            select d from TransferDismissedDocument d join fetch d.createdBy
            where d.documentId in :documentIds and d.removedAt is null""")
    List<TransferDismissedDocument> findActive(Collection<UUID> documentIds);
}
