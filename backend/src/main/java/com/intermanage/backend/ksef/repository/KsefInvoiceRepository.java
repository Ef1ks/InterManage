package com.intermanage.backend.ksef.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.ksef.entity.KsefInvoice;

/** Lista faktur stronami: {@link JpaSpecificationExecutor} z filtrem z {@link KsefInvoiceSearch}. */
public interface KsefInvoiceRepository extends JpaRepository<KsefInvoice, UUID>, JpaSpecificationExecutor<KsefInvoice>,
        KsefInvoiceTotalsRepository {

    /** IDWew z pobranych faktur firmy - do wyboru w ustawieniach sklepu. */
    interface SeenInternalId {
        String getInternalId();

        String getName();

        long getInvoiceCount();
    }

    /**
     * Bez JIT do końca transakcji: podzapytania filtrów (wprowadzone, znaczniki, reguły dostawców) podnoszą koszt planu
     * ponad {@code jit_above_cost}, a kompilacja to ok. 600 ms przy ok. 13 ms samego zapytania (produkcja, 20 tys.
     * faktur), przy każdym z trzech zapytań listy (strona, liczba, sumy).
     */
    @Query(value = "select set_config('jit', 'off', true)", nativeQuery = true)
    String disableJit();

    /**
     * Faktura jest już w pracy sklepów firmy: przypięta do dokumentu, w zwrocie do dostawcy, w weryfikacji piekarni,
     * w dostawie mięsa, zapisana z wprowadzania danych albo oznaczona jako wprowadzona. Taką fakturę otworzy każdy
     * z dostępem do faktur, także dostawcy spoza listy dostawców ({@code KsefSupplierAccessService.requireReadable}).
     */
    @Query(value = """
            select exists(select 1 from document_ksef_invoices where invoice_id = :id and unlinked_at is null)
                or exists(select 1 from supplier_return_invoices where invoice_id = :id and removed_at is null)
                or exists(select 1 from bakery_check_invoices where invoice_id = :id and removed_at is null)
                or exists(select 1 from meat_deliveries where ksef_invoice_id = :id)
                or exists(select 1 from data_entry_xml_exports where invoice_id = :id and deleted_at is null)
                or exists(select 1 from ksef_invoice_entries where invoice_id = :id)""", nativeQuery = true)
    boolean isAttached(UUID id);

    /** Faktury firmy, które poprawia ta korekta (po numerze KSeF, a bez niego po numerze faktury i sprzedawcy). */
    @Query(value = """
            select i.id from ksef_invoice_corrected c
            join ksef_invoices k on k.id = c.invoice_id
            join ksef_invoices i on i.nip = k.nip and (i.ksef_number = c.ksef_number
                or (c.ksef_number is null and i.invoice_number = c.invoice_number and i.seller_nip = k.seller_nip))
            where c.invoice_id = :id""", nativeQuery = true)
    List<UUID> findCorrectedIds(UUID id);

    @Query("""
            select r.internalId as internalId, max(r.name) as name, count(i) as invoiceCount
            from KsefInvoice i join i.internalIds r where i.nip = :nip
            group by r.internalId order by r.internalId""")
    List<SeenInternalId> findSeenInternalIds(String nip);

    @Query("select i from KsefInvoice i left join fetch i.internalIds where i.nip = :nip and i.ksefNumber in :numbers")
    List<KsefInvoice> findByKsefNumbers(String nip, Collection<String> numbers);

    Optional<KsefInvoice> findByIdAndNip(UUID id, String nip);

    /** Faktury firmy o numerach spośród podanych (wielkimi literami) - do dopasowania przyjęć po numerze. */
    @Query("""
            select distinct i from KsefInvoice i left join fetch i.internalIds
            where i.nip = :nip and upper(i.invoiceNumber) in :numbers""")
    List<KsefInvoice> findByInvoiceNumbers(String nip, Collection<String> numbers);

    long countByNip(String nip);

    /** Faktura firmy od sprzedawcy o tym numerze (numer wielkimi literami) - do pliku XML faktury. */
    @Query("""
            select i from KsefInvoice i left join fetch i.internalIds
            where i.nip = :nip and i.sellerNip = :sellerNip and upper(i.invoiceNumber) = :number""")
    List<KsefInvoice> findBySellerAndNumber(String nip, String sellerNip, String number);

    /** Korekty firmy bez odczytanych faktur korygowanych, z zapisanym już XML (odczyt bez KSeF). */
    @Query("""
            select i.id from KsefInvoice i
            where i.nip = :nip and i.invoiceType like 'Kor%' and i.correctedReadAt is null
              and i.sellerNip not in :ignored
              and exists (select 1 from KsefInvoiceXml x where x.invoiceId = i.id)
            order by i.issueDate desc, i.id""")
    List<UUID> findUnreadStoredCorrections(String nip, Collection<String> ignored, Pageable page);

    /** Korekty firmy z XML w bazie, których zmiany ilości nie liczono obecną regułą ({@code rule}). */
    @Query("""
            select i.id from KsefInvoice i
            where i.nip = :nip and i.invoiceType like 'Kor%'
              and (i.quantityChangeRule is null or i.quantityChangeRule < :rule)
              and exists (select 1 from KsefInvoiceXml x where x.invoiceId = i.id)
            order by i.id""")
    List<UUID> findCorrectionsToClassify(String nip, short rule, Pageable page);

    /** Korekty firmy bez odczytanych faktur korygowanych i bez XML (do pobrania z KSeF), od najnowszej. */
    @Query("""
            select i from KsefInvoice i
            where i.nip = :nip and i.invoiceType like 'Kor%' and i.correctedReadAt is null
              and i.sellerNip not in :ignored
              and not exists (select 1 from KsefInvoiceXml x where x.invoiceId = i.id)
            order by i.issueDate desc, i.id""")
    List<KsefInvoice> findUnreadCorrectionsToDownload(String nip, Collection<String> ignored, Pageable page);

    /** Ile korekt sprzedawcy czeka na odczyt faktur korygowanych. */
    @Query("""
            select count(i) from KsefInvoice i
            where i.nip = :nip and i.sellerNip in :sellerNips and i.invoiceType like 'Kor%'
              and i.correctedReadAt is null""")
    long countUnreadCorrections(String nip, Collection<String> sellerNips);

    /**
     * Korekty firmy, które korygują fakturę o numerze KSeF z {@code ksefNumbers} albo o numerze z {@code numbers}
     * (wielkimi literami); kto co koryguje, sprawdza się potem po {@link KsefInvoice#getCorrectedInvoices()}.
     */
    @Query("""
            select distinct i from KsefInvoice i join i.correctedInvoices r
            where i.nip = :nip and (r.ksefNumber in :ksefNumbers or upper(r.invoiceNumber) in :numbers)""")
    List<KsefInvoice> findCorrectionsOf(String nip, Collection<String> ksefNumbers, Collection<String> numbers);

    /** Sprzedawcy faktur firmy z okresu: NIP i nazwa (dostawa z samą nazwą dostawcy, bez NIP-u). */
    @Query("""
            select distinct i.sellerNip as nip, i.sellerName as name from KsefInvoice i
            where i.nip = :nip and i.sellerNip is not null and i.issueDate between :from and :to""")
    List<Seller> findSellers(String nip, java.time.LocalDate from, java.time.LocalDate to);

    interface Seller {
        String getNip();

        String getName();
    }

    /** Faktury i korekty sprzedawcy wystawione w okresie (dopasowanie dostawy z telefonu do faktury). */
    @Query("""
            select i from KsefInvoice i where i.nip = :nip and i.sellerNip = :sellerNip
            and i.issueDate between :from and :to order by i.issueDate desc""")
    List<KsefInvoice> findOfSeller(String nip, String sellerNip, java.time.LocalDate from, java.time.LocalDate to);

    /** Refaktury bazy firmy z okresu (z kodem dostawcy z XML, tak jak w XML, z zerami wiodącymi). */
    @Query("""
            select i from KsefInvoice i where i.nip = :nip and i.baseSupplierCode is not null
            and i.issueDate between :from and :to order by i.issueDate desc""")
    List<KsefInvoice> findBaseRebilled(String nip, java.time.LocalDate from, java.time.LocalDate to);

    /**
     * Faktury sprzedawcy i refaktury bazy z jego kodami (bez zer wiodących, lista niepusta) z całej historii,
     * wystawione najbliżej podanego dnia.
     */
    @Query(value = """
            select * from ksef_invoices i where i.nip = :nip
            and (i.seller_nip = :sellerNip
                or (i.base_supplier_code is not null and ltrim(btrim(i.base_supplier_code), '0') in (:codes)))
            order by abs(i.issue_date - cast(:day as date)), i.issue_date desc, i.id
            limit :size""", nativeQuery = true)
    List<KsefInvoice> findClosestOfSeller(String nip, String sellerNip, Collection<String> codes,
            java.time.LocalDate day, int size);
}
