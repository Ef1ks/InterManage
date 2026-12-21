package com.intermanage.backend.produceorder.repository;

import java.time.LocalDate;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.produceorder.entity.ProduceLeafletForm;

public interface ProduceLeafletFormRepository extends JpaRepository<ProduceLeafletForm, UUID> {

    Optional<ProduceLeafletForm> findBySourceKey(String sourceKey);

    List<ProduceLeafletForm> findBySourceKeyIn(Collection<String> sourceKeys);

    List<ProduceLeafletForm> findByPortalNumberInAndReplacedAtIsNull(Collection<Integer> portalNumbers);

    /** Zapowiedzi kończące się od podanego dnia, od najbliższych. */
    @Query("""
            select f from ProduceLeafletForm f
            where f.replacedAt is null and f.validTo >= :since
            order by f.validFrom, f.validTo, f.portalNumber
            """)
    List<ProduceLeafletForm> findSince(LocalDate since);
}
