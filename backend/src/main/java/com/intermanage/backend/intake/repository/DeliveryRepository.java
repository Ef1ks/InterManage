package com.intermanage.backend.intake.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.intake.entity.Delivery;

public interface DeliveryRepository extends JpaRepository<Delivery, UUID> {

    @Query("select d from Delivery d where d.id = :id and d.storeId = :storeId")
    @EntityGraph(attributePaths = {"supplier", "createdBy", "confirmedBy", "cancelledBy"})
    Optional<Delivery> findInStore(UUID storeId, UUID id);

    /** Dostawy sklepu od {@code from}, najnowsze najpierw. */
    @Query("select d from Delivery d where d.storeId = :storeId and d.createdAt >= :from order by d.createdAt desc")
    @EntityGraph(attributePaths = {"supplier", "createdBy", "confirmedBy", "cancelledBy"})
    List<Delivery> findSince(UUID storeId, Instant from);

    /** Dostawy z temperaturą w okresie, do rejestru temperatur, najstarsze najpierw (bez anulowanych). */
    @Query("""
            select d from Delivery d where d.storeId = :storeId and d.cancelledAt is null
            and d.createdAt >= :from and d.createdAt < :to
            and (d.chilledTemperature is not null or d.frozenTemperature is not null)
            order by d.createdAt""")
    @EntityGraph(attributePaths = {"supplier", "createdBy"})
    List<Delivery> findWithTemperatures(UUID storeId, Instant from, Instant to);

    /** Potwierdzone dostawy sklepów w trybie testowym bez faktury (do dopasowania), od {@code from}. */
    @Query("""
            select d from Delivery d where d.cancelledAt is null and d.ksefInvoiceId is null
            and d.status = com.intermanage.backend.intake.entity.DeliveryStatus.CONFIRMED and d.createdAt >= :from
            and d.storeId in (select s.id from Store s where s.testMode = true)""")
    @EntityGraph(attributePaths = {"supplier"})
    List<Delivery> findWithoutInvoice(Instant from);

    /** Dostawy z rozbieżnością „korekta”, które mają fakturę, a jeszcze nie korektę. */
    @Query("""
            select d from Delivery d where d.cancelledAt is null and d.ksefInvoiceId is not null
            and d.correctionInvoiceId is null and d.quantitiesMatch = false
            and d.discrepancyResolution = com.intermanage.backend.intake.entity.DiscrepancyResolution.CORRECTION
            and d.createdAt >= :from and d.storeId in (select s.id from Store s where s.testMode = true)""")
    List<Delivery> findWaitingForCorrection(Instant from);

    /** Niewprowadzone dostawy sklepów testowych zgłoszone przed {@code before}, jeszcze bez powiadomienia SLA. */
    @Query("""
            select d from Delivery d where d.cancelledAt is null and d.slaNotifiedAt is null
            and (d.entryState is null or d.entryState <> com.intermanage.backend.intake.entity.EntryState.ENTERED)
            and d.createdAt < :before and d.createdAt >= :from
            and d.storeId in (select s.id from Store s where s.testMode = true)""")
    @EntityGraph(attributePaths = {"supplier"})
    List<Delivery> findOverdue(Instant from, Instant before);

    /** Dostawy (bez anulowanych) z tą fakturą albo korektą, do blokady podwójnego przypięcia. */
    @Query("""
            select d from Delivery d where d.cancelledAt is null
            and (d.ksefInvoiceId in :invoiceIds or d.correctionInvoiceId in :invoiceIds)""")
    List<Delivery> findByInvoices(Collection<UUID> invoiceIds);

    Optional<Delivery> findByXmlQueueItemId(UUID xmlQueueItemId);

    List<Delivery> findByCloseJobId(UUID closeJobId);

    /** Dostawy w kolejce zamknięć (wszystkie sklepy), od najdawniej czekającej. */
    @Query("""
            select d from Delivery d where d.closeQueuedAt is not null
            and d.entryState = com.intermanage.backend.intake.entity.EntryState.SAVING
            order by d.closeQueuedAt""")
    List<Delivery> findQueuedForClose();

    Optional<Delivery> findByDepositJobId(UUID depositJobId);

    /** Dostawy w trakcie wprowadzania albo przerwane (zapis, zamykanie, błąd), do sprawdzenia, czy faktura już weszła. */
    @Query("""
            select d from Delivery d where d.cancelledAt is null and d.ksefInvoiceId is not null
            and d.entryState in (com.intermanage.backend.intake.entity.EntryState.SAVING,
                com.intermanage.backend.intake.entity.EntryState.CLOSING,
                com.intermanage.backend.intake.entity.EntryState.FAILED)""")
    List<Delivery> findUnfinishedEntries();

    /**
     * Dostawy sklepu z plikiem nowych artykułów, które czekają na makro CADBEZP: plik XML faktury powstaje dopiero po
     * nim, bo program sklepu wczytuje fakturę z folderu sam, a bez artykułów wczytałby ją z błędami.
     */
    @Query("""
            select d from Delivery d where d.storeId = :storeId
            and d.entryState = com.intermanage.backend.intake.entity.EntryState.SAVING
            and d.productFileItemId is not null and d.xmlQueueItemId is null""")
    List<Delivery> findWaitingForProductFile(UUID storeId);

    /** Potwierdzone dostawy z fakturą, gotowe do automatu (dostawca z automatem sprawdza serwis). */
    @Query("""
            select d from Delivery d where d.cancelledAt is null and d.ksefInvoiceId is not null
            and d.entryState is null and d.supplier is not null
            and d.status = com.intermanage.backend.intake.entity.DeliveryStatus.CONFIRMED and d.createdAt >= :from
            and d.storeId in (select s.id from Store s where s.testMode = true)""")
    @EntityGraph(attributePaths = {"supplier"})
    List<Delivery> findReadyForEntry(Instant from);

    /** Trafność automatu: dostawy wprowadzone przez serwer i te bez poprawek w podglądzie, po dostawcy. */
    @Query("""
            select d.supplier.id as supplierId, count(d) as entered,
            sum(case when d.entryEdits = 0 then 1 else 0 end) as withoutEdits
            from Delivery d where d.storeId = :storeId and d.cancelledAt is null and d.supplier is not null
            and d.entryState = com.intermanage.backend.intake.entity.EntryState.ENTERED
            group by d.supplier.id""")
    List<SupplierAccuracy> accuracy(UUID storeId);

    interface SupplierAccuracy {
        UUID getSupplierId();

        long getEntered();

        long getWithoutEdits();
    }
}
