package com.intermanage.backend.sales.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.sales.entity.TurnoverRule;

public interface TurnoverRuleRepository extends JpaRepository<TurnoverRule, UUID> {

    /** Odpowiedzi bez znacznika (z kolumną bez znacznika albo „nie liczyć”), po nazwie dostawcy i kodzie. */
    @Query("""
            select r from TurnoverRule r left join fetch r.category c
            where r.deletedAt is null and (c is null or c.deletedAt is null)
            order by lower(r.supplierName), r.nip, r.code""")
    List<TurnoverRule> findActive();

    @Query("select r from TurnoverRule r where r.deletedAt is null and r.nip in :nips")
    List<TurnoverRule> findActiveByNips(Collection<String> nips);
}
