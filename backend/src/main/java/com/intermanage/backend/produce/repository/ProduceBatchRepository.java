package com.intermanage.backend.produce.repository;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.produce.entity.ProduceBatch;

public interface ProduceBatchRepository extends JpaRepository<ProduceBatch, UUID> {

    Optional<ProduceBatch> findByIdAndStoreId(UUID id, UUID storeId);

    boolean existsByBaseDeliveryId(UUID baseDeliveryId);

    boolean existsByXmlExportId(UUID xmlExportId);

    /** Dostawy sklepu od chwili {@code since}, od najnowszej. */
    @Query("""
            select b from ProduceBatch b
            where b.storeId = :storeId and b.createdAt >= :since
            order by b.createdAt desc""")
    List<ProduceBatch> findRecent(UUID storeId, Instant since);

    /** Niezaakceptowane dostawy wszystkich sklepów wczytane między {@code since} a {@code before}. */
    @Query("""
            select b from ProduceBatch b
            where b.acceptedAt is null and b.createdAt < :before and b.createdAt >= :since""")
    List<ProduceBatch> findUnacceptedBefore(Instant before, Instant since);
}
