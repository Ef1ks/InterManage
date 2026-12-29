package com.intermanage.backend.transfernote.repository;

import java.time.Instant;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.transfernote.entity.TransferReminder;

public interface TransferReminderRepository extends JpaRepository<TransferReminder, UUID> {

    boolean existsBySubjectIdAndStageAndSinceAndHours(UUID subjectId, TransferReminder.Stage stage, Instant since,
            int hours);
}
