package com.intermanage.backend.supplierreturn.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.supplierreturn.entity.SupplierReturnInvoice;

public interface SupplierReturnInvoiceRepository extends JpaRepository<SupplierReturnInvoice, UUID> {

    /** Korekty z KSeF zwrotów od najstarszego podpięcia. */
    @Query("""
            select i from SupplierReturnInvoice i join fetch i.invoice
            where i.returnId in :returnIds order by i.createdAt""")
    List<SupplierReturnInvoice> findByReturns(Collection<UUID> returnIds);

    /** Korekty z KSeF przypięte już do innego (nieusuniętego) zwrotu. */
    @Query(value = """
            select i.invoice_id from supplier_return_invoices i
            join supplier_returns r on r.id = i.return_id
            where r.store_id = :storeId and r.deleted_at is null and r.id <> :returnId
            """, nativeQuery = true)
    List<UUID> findTaken(UUID storeId, UUID returnId);
}
