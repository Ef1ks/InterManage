package com.intermanage.backend.sales.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.sales.entity.SupplierTaskAnswer;

public interface SupplierTaskAnswerRepository extends JpaRepository<SupplierTaskAnswer, UUID> {

    @Query("""
            select a from SupplierTaskAnswer a where a.deletedAt is null
            order by lower(a.supplierName), a.nip, a.code""")
    List<SupplierTaskAnswer> findActive();

    @Query("select a from SupplierTaskAnswer a where a.deletedAt is null and a.nip in :nips")
    List<SupplierTaskAnswer> findActiveByNips(Collection<String> nips);
}
