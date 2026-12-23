package com.intermanage.backend.produceorder.repository;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.produceorder.entity.ProduceLeafletLine;

public interface ProduceLeafletLineRepository extends JpaRepository<ProduceLeafletLine, UUID> {

    @Query("""
            select l from ProduceLeafletLine l join fetch l.form f left join fetch l.kind
            where f.replacedAt is null and f.validTo >= :since
            order by l.lineNo
            """)
    List<ProduceLeafletLine> findSince(LocalDate since);

    List<ProduceLeafletLine> findByFormIdOrderByLineNo(UUID formId);

    /** Zapowiedziane artykuły z rodzajem, których promocja nachodzi na okres. */
    @Query("""
            select l from ProduceLeafletLine l join fetch l.form f join fetch l.kind k
            where f.promotional = true and f.replacedAt is null and k.deletedAt is null and f.validTo >= :from and f.validFrom <= :to
            order by f.validFrom, f.portalNumber, l.lineNo
            """)
    List<ProduceLeafletLine> findPromoted(LocalDate from, LocalDate to);
}
