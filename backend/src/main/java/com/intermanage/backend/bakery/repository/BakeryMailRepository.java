package com.intermanage.backend.bakery.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.bakery.entity.BakeryMail;

public interface BakeryMailRepository extends JpaRepository<BakeryMail, UUID> {

    /** Maile do dostawcy wysłane ze sklepu od {@code since}, najnowsze pierwsze. */
    @Query("""
            select m from BakeryMail m left join fetch m.invoice left join fetch m.sentBy
            where m.storeId = :storeId and m.supplier.id = :supplierId and m.sentAt >= :since order by m.sentAt desc""")
    List<BakeryMail> findOfSupplier(UUID storeId, UUID supplierId, Instant since);

    @Query("select m from BakeryMail m where m.id = :id and m.storeId = :storeId and m.supplier.id = :supplierId")
    Optional<BakeryMail> findOfSupplier(UUID storeId, UUID supplierId, UUID id);

    /** Message-ID wysłanych maili tego dostawcy, do wątku przy odpowiedzi. */
    @Query("select m.messageId from BakeryMail m where m.storeId = :storeId and m.supplier.id = :supplierId order by m.sentAt")
    List<String> findMessageIds(UUID storeId, UUID supplierId);
}
