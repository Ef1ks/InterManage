package com.intermanage.backend.supplierreturn.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.supplierreturn.entity.SupplierReturnInvoiceLine;

public interface SupplierReturnInvoiceLineRepository extends JpaRepository<SupplierReturnInvoiceLine, UUID> {

    @Query("select l from SupplierReturnInvoiceLine l where l.returnId in :returnIds and l.removedAt is null")
    List<SupplierReturnInvoiceLine> findActive(Collection<UUID> returnIds);
}
