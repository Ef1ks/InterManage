package com.intermanage.backend.supplierreturn.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.supplierreturn.entity.SupplierReturnDocument;

public interface SupplierReturnDocumentRepository extends JpaRepository<SupplierReturnDocument, UUID> {

    /** Bony zwrotów od najstarszego podpięcia. */
    @Query("""
            select d from SupplierReturnDocument d join fetch d.document
            where d.returnId in :returnIds order by d.createdAt""")
    List<SupplierReturnDocument> findByReturns(Collection<UUID> returnIds);

    /** Bony korekt przypięte już do innego (nieusuniętego) zwrotu. */
    @Query(value = """
            select d.document_id from supplier_return_documents d
            join supplier_returns r on r.id = d.return_id
            where r.store_id = :storeId and r.deleted_at is null and r.id <> :returnId and d.role = 'CORRECTION'
            """, nativeQuery = true)
    List<UUID> findTakenCorrections(UUID storeId, UUID returnId);
}
