package com.intermanage.backend.produceorder.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.produceorder.entity.ProduceCalendarRun;

public interface ProduceCalendarRunRepository extends JpaRepository<ProduceCalendarRun, UUID> {

    Optional<ProduceCalendarRun> findFirstByOrderByStartedAtDesc();

    List<ProduceCalendarRun> findByStatus(ProduceCalendarRun.Status status);
}
