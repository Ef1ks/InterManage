package com.intermanage.backend.transfernote.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.transfernote.entity.TransferNoteLine;

public interface TransferNoteLineRepository extends JpaRepository<TransferNoteLine, UUID> {

    List<TransferNoteLine> findByNoteIdOrderByPosition(UUID noteId);

    List<TransferNoteLine> findByNoteIdIn(Collection<UUID> noteIds);
}
