package com.intermanage.backend.supplier.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.supplier.entity.SupplierNipLink;

public interface SupplierNipLinkRepository extends JpaRepository<SupplierNipLink, UUID> {

    /** Obowiązujące decyzje firmy (połączenia i odrzucenia), od najnowszej. */
    @Query("""
            select l from SupplierNipLink l left join fetch l.createdBy
            where l.companyKey = :companyKey and l.deletedAt is null order by l.createdAt desc""")
    List<SupplierNipLink> findActive(String companyKey);

    @Query("select l from SupplierNipLink l where l.id = :id and l.companyKey = :companyKey")
    Optional<SupplierNipLink> findOfCompany(String companyKey, UUID id);
}
