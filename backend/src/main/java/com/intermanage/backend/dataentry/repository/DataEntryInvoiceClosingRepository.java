package com.intermanage.backend.dataentry.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.dataentry.entity.DataEntryInvoiceClosing;

public interface DataEntryInvoiceClosingRepository extends JpaRepository<DataEntryInvoiceClosing, UUID> {

    Optional<DataEntryInvoiceClosing> findByStoreIdAndSupplierCodeAndDocumentNumber(UUID storeId, String supplierCode,
            String documentNumber);

    /**
     * Lista „Zamknij faktury”: bez faktur dostaw, które Przyjęcie dostaw właśnie samo zapisuje albo zamyka, bo druga
     * osoba zamykała je stąd jeszcze raz (10024, 28.12.2026: makro o 9:30 z listy i o 10:00 z dostawy). Dostawa z
     * błędem zostaje na liście.
     */
    @Query("""
            select c from DataEntryInvoiceClosing c where c.storeId = :storeId and c.deletedAt is null
            and not exists (select 1 from DataEntryXmlExport e, Delivery d where e.id = c.exportId
                and d.storeId = c.storeId and d.ksefInvoiceId = e.invoiceId and d.cancelledAt is null
                and d.entryState in (com.intermanage.backend.intake.entity.EntryState.SAVING,
                    com.intermanage.backend.intake.entity.EntryState.CLOSING))
            order by c.createdAt desc, c.id desc""")
    List<DataEntryInvoiceClosing> findListed(UUID storeId);

    List<DataEntryInvoiceClosing> findByStoreIdAndIdIn(UUID storeId, Collection<UUID> ids);

    List<DataEntryInvoiceClosing> findByStoreIdAndDocumentNumberAndDeletedAtIsNull(UUID storeId,
            String documentNumber);

    List<DataEntryInvoiceClosing> findByStoreIdAndNewArticlesExport_FileNameIn(UUID storeId,
            Collection<String> fileNames);

    /**
     * Wpisy faktury z KSeF na liście zamknięć, pod każdym kodem dostawcy: plik z tej faktury albo plik bez
     * niej (z dysku, wpisany ręcznie) z jej numerem i NIP-em sprzedawcy.
     */
    @Query("""
            select c from DataEntryInvoiceClosing c, DataEntryXmlExport e, KsefInvoice i
            where e.id = c.exportId and i.id = :invoiceId and c.storeId = :storeId
            and c.deletedAt is null
            and (e.invoiceId = i.id or (e.invoiceId is null and e.supplierNip = i.sellerNip
                and upper(c.documentNumber) = upper(trim(i.invoiceNumber))))""")
    List<DataEntryInvoiceClosing> findOfInvoice(UUID storeId, UUID invoiceId);
}
