package com.intermanage.backend.bakery.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.mail.entity.InboundMail;
import com.intermanage.backend.supplier.entity.Supplier;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

/** Mail do piekarni wysłany ze skrzynki ofert (opis w V311__bakery_mails.sql). */
@Entity
@Table(name = "bakery_mails")
public class BakeryMail {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "supplier_id", nullable = false, updatable = false)
    private Supplier supplier;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "check_id", nullable = false, updatable = false)
    private BakeryCheck check;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "invoice_id", updatable = false)
    private KsefInvoice invoice;

    @Column(name = "from_address", nullable = false, length = 320, updatable = false)
    private String fromAddress;

    @Column(name = "to_address", nullable = false, length = 320, updatable = false)
    private String toAddress;

    @Column(nullable = false, length = 1000, updatable = false)
    private String subject;

    @Column(nullable = false, updatable = false, columnDefinition = "text")
    private String body;

    @Column(name = "message_id", nullable = false, length = 998, updatable = false)
    private String messageId;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "in_reply_to_id", updatable = false)
    private InboundMail inReplyTo;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "sent_by", updatable = false)
    private AppUser sentBy;

    @Column(name = "sent_at", nullable = false, updatable = false)
    private Instant sentAt;

    protected BakeryMail() {
    }

    public BakeryMail(BakeryCheck check, KsefInvoice invoice, String fromAddress, String toAddress, String subject,
            String body, String messageId, InboundMail inReplyTo, AppUser sentBy) {
        this.storeId = check.getStoreId();
        this.supplier = check.getSupplier();
        this.check = check;
        this.invoice = invoice;
        this.fromAddress = fromAddress;
        this.toAddress = toAddress;
        this.subject = subject;
        this.body = body;
        this.messageId = messageId;
        this.inReplyTo = inReplyTo;
        this.sentBy = sentBy;
        this.sentAt = Instant.now();
    }

    public UUID getId() {
        return id;
    }

    public BakeryCheck getCheck() {
        return check;
    }

    public KsefInvoice getInvoice() {
        return invoice;
    }

    public String getFromAddress() {
        return fromAddress;
    }

    public String getToAddress() {
        return toAddress;
    }

    public String getSubject() {
        return subject;
    }

    public String getBody() {
        return body;
    }

    public String getMessageId() {
        return messageId;
    }

    public AppUser getSentBy() {
        return sentBy;
    }

    public Instant getSentAt() {
        return sentAt;
    }
}
