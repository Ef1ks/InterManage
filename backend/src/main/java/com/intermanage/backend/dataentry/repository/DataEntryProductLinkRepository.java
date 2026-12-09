package com.intermanage.backend.dataentry.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.Query;
import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.dataentry.entity.DataEntryProductLink;

public interface DataEntryProductLinkRepository extends JpaRepository<DataEntryProductLink, UUID> {

    Optional<DataEntryProductLink> findByStoreIdAndSellerNipAndInvoiceCodeAndDeletedAtIsNull(UUID storeId,
            String sellerNip, String invoiceCode);

    Optional<DataEntryProductLink> findByIdAndStoreId(UUID id, UUID storeId);

    interface ActiveLink {
        UUID getId();

        String getCode();

        String getEan();
    }

    /** Aktywne przypięcia kodów dostawcy z bieżącym EAN-em artykułu. */
    @Query("""
            select l.id as id, l.invoiceCode as code, p.ean as ean
            from DataEntryProductLink l join l.product p
            where l.store.id = :storeId and l.sellerNip = :sellerNip and l.deletedAt is null
                and l.invoiceCode in :codes""")
    List<ActiveLink> findActive(UUID storeId, String sellerNip, Collection<String> codes);

    /** EAN-y artykułów, do których ten kod dostawcy jest przypięty w innych sklepach (najnowsze przypięcie najpierw). */
    @Query("""
            select p.ean from DataEntryProductLink l join l.product p
            where l.store.id in :storeIds and l.store.id <> :storeId and l.sellerNip = :sellerNip
                and l.invoiceCode = :code and l.deletedAt is null and p.ean <> ''
            order by l.createdAt desc""")
    List<String> findEansElsewhere(UUID storeId, Collection<UUID> storeIds, String sellerNip, String code);
}
