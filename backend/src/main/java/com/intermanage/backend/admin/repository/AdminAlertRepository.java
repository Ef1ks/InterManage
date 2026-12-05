package com.intermanage.backend.admin.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;

import com.intermanage.backend.admin.entity.AdminAlert;
import com.intermanage.backend.admin.entity.AlertRule;

public interface AdminAlertRepository extends JpaRepository<AdminAlert, UUID>, JpaSpecificationExecutor<AdminAlert> {

    Optional<AdminAlert> findByRuleAndSubjectAndResolvedAtIsNull(AlertRule rule, String subject);

    /** Sprawdzony niedawno (w oknie reguły): te same zdarzenia nie otwierają go od razu znowu. */
    boolean existsByRuleAndSubjectAndResolvedAtAfter(AlertRule rule, String subject, Instant after);

    List<AdminAlert> findByResolvedAtIsNullOrderByLastSeenAtDesc();

    long countByResolvedAtIsNull();
}
