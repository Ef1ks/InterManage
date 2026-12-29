package com.intermanage.backend.supplierreturn.repository;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.supplierreturn.entity.SupplierReturn;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnEvent;
import com.intermanage.backend.supplierreturn.entity.SupplierReturnLine;

public interface SupplierReturnRepository extends JpaRepository<SupplierReturn, UUID> {

    @Query("""
            select r from SupplierReturn r left join fetch r.supplier left join fetch r.createdBy
            where r.storeId = :storeId and r.deletedAt is null order by r.createdAt desc""")
    List<SupplierReturn> findLatest(UUID storeId, Limit limit);

    @Query("""
            select count(r) from SupplierReturn r where r.storeId = :storeId and r.deletedAt is null
            and r.status in ('NEW', 'REPORTED', 'IN_PROGRESS', 'ACCEPTED', 'PARTIAL')""")
    long countOpen(UUID storeId);

    @Query("select l from SupplierReturnLine l where l.returnId in :ids order by l.returnId, l.position")
    List<SupplierReturnLine> findLines(Collection<UUID> ids);

    @Query("""
            select e from SupplierReturnEvent e left join fetch e.createdBy
            where e.returnId = :id order by e.createdAt""")
    List<SupplierReturnEvent> findEvents(UUID id);

    /** Dokument z liczbą artykułów wspólnych ze zwrotem (po ITM8 albo EAN-ie bez zer wiodących). */
    interface DocumentCandidate {
        UUID getId();

        String getType();

        String getNumber();

        LocalDateTime getDocumentDate();

        String getSupplierDocumentNumber();

        java.math.BigDecimal getPurchaseValue();

        long getCommon();
    }

    /**
     * Przyjęcia albo korekty sklepu z artykułami zwrotu, najpierw z największą liczbą wspólnych. Dla każdego artykułu
     * {@code perArticle} najnowszych dokumentów, a nie jeden limit na całość: przy zwrocie z wieloma artykułami bony
     * z jednym z nich wypadały za bonami z większą częścią zwrotu.
     */
    @Query(value = """
            with hits as (
              select distinct d.id, d.document_date, d.number, coalesce(l.itm8, ltrim(l.ean, '0')) as article
              from documents d
              join document_lines l on l.document_id = d.id
              where d.store_id = :storeId and d.type in (:types) and d.error_marked_at is null
                and d.document_date >= :since
                and (:anySupplier or ltrim(l.supplier_code, '0') in (:supplierCodes))
                and (l.itm8 in (:itm8s) or ltrim(l.ean, '0') in (:eans))
            ), ranked as (
              select h.id, row_number() over (partition by h.article order by h.document_date desc, h.number desc) as newest
              from hits h
            )
            select d.id as id, d.type as type, d.number as number, d.document_date as documentDate,
                   d.supplier_document_number as supplierDocumentNumber, d.purchase_value as purchaseValue,
                   count(*) as common
            from ranked r
            join documents d on d.id = r.id
            group by d.id
            having min(r.newest) <= :perArticle
            order by common desc, d.document_date desc
            """, nativeQuery = true)
    List<DocumentCandidate> findDocumentCandidates(UUID storeId, Collection<String> types, LocalDateTime since,
            boolean anySupplier, Collection<String> supplierCodes, Collection<String> itm8s, Collection<String> eans,
            int perArticle);

    /**
     * Pozycja dokumentu z artykułem zwrotu (po ITM8 albo EAN-ie bez zer wiodących), do pokazania, co się zgadza: z
     * ilością (ze znakiem, korekta na minus) i ceną zakupu.
     */
    interface DocumentArticle {
        UUID getDocumentId();

        String getItm8();

        String getEan();

        java.math.BigDecimal getQuantity();

        java.math.BigDecimal getPurchasePrice();
    }

    @Query(value = """
            select l.document_id as documentId, l.itm8 as itm8, ltrim(l.ean, '0') as ean, l.quantity as quantity,
                   l.purchase_price as purchasePrice
            from document_lines l
            where l.document_id in (:documentIds) and (l.itm8 in (:itm8s) or ltrim(l.ean, '0') in (:eans))
            """, nativeQuery = true)
    List<DocumentArticle> findDocumentArticles(Collection<UUID> documentIds, Collection<String> itm8s,
            Collection<String> eans);

    @Query(value = "select x.content from ksef_invoice_xml x where x.invoice_id = :invoiceId", nativeQuery = true)
    List<byte[]> findInvoiceXml(UUID invoiceId);

    interface InvoiceXml {
        UUID getId();

        byte[] getContent();
    }

    @Query(value = "select x.invoice_id as id, x.content as content from ksef_invoice_xml x where x.invoice_id in (:ids)",
            nativeQuery = true)
    List<InvoiceXml> findInvoiceXmls(Collection<UUID> ids);

    /** Korekta z KSeF od dostawcy (po NIP-ach sprzedawcy, także sprzed zmiany firmy) w firmie sklepu. */
    interface InvoiceCandidate {
        UUID getId();

        String getInvoiceNumber();

        LocalDate getIssueDate();

        java.math.BigDecimal getNetAmount();
    }

    @Query(value = """
            select i.id as id, i.invoice_number as invoiceNumber, i.issue_date as issueDate,
                   i.net_amount as netAmount
            from ksef_invoices i
            where i.nip = :companyNip and i.seller_nip in (:sellerNips) and i.invoice_type like 'Kor%'
              and i.issue_date >= :since
            order by i.issue_date desc
            limit 60
            """, nativeQuery = true)
    List<InvoiceCandidate> findInvoiceCandidates(String companyNip, Collection<String> sellerNips, LocalDate since);

    /** Ostatni dostawca każdego artykułu z przyjęć PZ, do podpowiedzi dostawcy zwrotu. */
    @Query(value = """
            select ltrim(supplier_code, '0') from (
              select distinct on (l.itm8) l.supplier_code
              from document_lines l
              join documents d on d.id = l.document_id and d.error_marked_at is null
              where d.store_id = :storeId and d.type = 'PZ' and l.quantity > 0 and l.itm8 in (:itm8s)
                and l.supplier_code is not null
              order by l.itm8, d.document_date desc, d.number desc
            ) last
            group by ltrim(supplier_code, '0')
            order by count(*) desc
            limit 1
            """, nativeQuery = true)
    List<String> findMostCommonLastSupplier(UUID storeId, Collection<String> itm8s);

    @Query(value = """
            select s.id from suppliers s
            where s.store_id = :storeId and s.code is not null and ltrim(s.code, '0') = :code
            limit 1""", nativeQuery = true)
    List<UUID> findSupplierByCode(UUID storeId, String code);
}
