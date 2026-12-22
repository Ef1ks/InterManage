package com.intermanage.backend.bakery.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.bakery.dto.BakeryRecentSupplier;
import com.intermanage.backend.bakery.entity.BakeryCheck;
import com.intermanage.backend.bakery.entity.BakeryCheckDocument;
import com.intermanage.backend.bakery.entity.BakeryCheckInvoice;

public interface BakeryCheckRepository extends JpaRepository<BakeryCheck, UUID> {

    Optional<BakeryCheck> findByIdAndStoreId(UUID id, UUID storeId);

    @Query("""
            select c from BakeryCheck c join fetch c.supplier left join fetch c.createdBy
            where c.storeId = :storeId and c.supplier.id = :supplierId and c.deletedAt is null
            order by c.createdAt desc""")
    List<BakeryCheck> findBySupplier(UUID storeId, UUID supplierId, Limit limit);

    /** Dostawcy weryfikacji sklepu, od ostatnio sprawdzanego. */
    @Query("""
            select new com.intermanage.backend.bakery.dto.BakeryRecentSupplier(s.id, s.name, max(c.createdAt), count(c))
            from BakeryCheck c join c.supplier s
            where c.storeId = :storeId and c.deletedAt is null
            group by s.id, s.name order by max(c.createdAt) desc""")
    List<BakeryRecentSupplier> findRecentSuppliers(UUID storeId, Limit limit);

    @Query("""
            select d from BakeryCheckDocument d join fetch d.document
            where d.check.id in :checkIds and d.removedAt is null order by d.addedAt""")
    List<BakeryCheckDocument> findDocuments(Collection<UUID> checkIds);

    @Query("""
            select i from BakeryCheckInvoice i join fetch i.invoice
            where i.check.id in :checkIds and i.removedAt is null order by i.addedAt""")
    List<BakeryCheckInvoice> findInvoices(Collection<UUID> checkIds);

    /** Przypięcia podanych przyjęć do weryfikacji (nieusuniętych). */
    @Query("""
            select d from BakeryCheckDocument d join fetch d.check c
            where d.document.id in :documentIds and d.removedAt is null and c.deletedAt is null""")
    List<BakeryCheckDocument> findActiveByDocuments(Collection<UUID> documentIds);

    /** Czy któraś faktura czeka na korektę po błędach wysłanych od {@code since} (skrzynka jest wtedy sprawdzana). */
    @Query("""
            select count(i) > 0 from BakeryCheckInvoice i
            where i.removedAt is null and i.correctionClosedAt is null and i.correctionRequestedAt >= :since""")
    boolean anyAwaitingCorrection(java.time.Instant since);
}
