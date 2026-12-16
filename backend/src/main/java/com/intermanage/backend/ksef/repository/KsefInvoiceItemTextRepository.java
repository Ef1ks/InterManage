package com.intermanage.backend.ksef.repository;

import java.util.List;
import java.util.UUID;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.ksef.entity.KsefInvoiceItemText;

public interface KsefInvoiceItemTextRepository extends JpaRepository<KsefInvoiceItemText, UUID> {

    /** Zapis albo podmiana; bez wyścigu między uzupełnianiem w tle a pobieraniem faktur. */
    @Modifying
    @Query(value = """
            insert into ksef_invoice_item_texts (invoice_id, content) values (:invoiceId, :content)
            on conflict (invoice_id) do update set content = excluded.content""", nativeQuery = true)
    void store(UUID invoiceId, String content);

    /** Faktury z XML w bazie, których pozycji jeszcze nie ma. */
    @Query("""
            select x.invoiceId from KsefInvoiceXml x
            where not exists (select 1 from KsefInvoiceItemText t where t.invoiceId = x.invoiceId)""")
    List<UUID> findMissing(Pageable page);
}
