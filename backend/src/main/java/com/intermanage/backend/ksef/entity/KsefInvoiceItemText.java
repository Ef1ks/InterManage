package com.intermanage.backend.ksef.entity;

import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Nazwy i kody pozycji faktury z XML, do wyszukiwania faktury po produkcie (format:
 * {@link com.intermanage.backend.ksef.component.InvoiceItemText}). Nieczytelny XML ma pusty tekst.
 */
@Entity
@Table(name = "ksef_invoice_item_texts")
public class KsefInvoiceItemText {

    @Id
    @Column(name = "invoice_id")
    private UUID invoiceId;

    @Column(nullable = false, columnDefinition = "text")
    private String content;

    protected KsefInvoiceItemText() {
    }

    public UUID getInvoiceId() {
        return invoiceId;
    }

    public String getContent() {
        return content;
    }
}
