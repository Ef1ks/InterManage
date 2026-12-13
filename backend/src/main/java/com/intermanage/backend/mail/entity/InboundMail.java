package com.intermanage.backend.mail.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Basic;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/**
 * Mail pobrany ze skrzynki IMAP. Cała treść ({@code raw}, format RFC 822) zostaje, żeby po poprawce odczytu dało się go
 * wczytać jeszcze raz; {@code handler} to moduł, który go przyjął.
 */
@Entity
@Table(name = "inbound_mails")
public class InboundMail {

    private static final int MAX_ERROR_LENGTH = 2000;

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(nullable = false, length = 320, updatable = false)
    private String mailbox;

    @Column(name = "message_id", nullable = false, length = 998, updatable = false)
    private String messageId;

    @Column(name = "from_address", length = 320, updatable = false)
    private String fromAddress;

    @Column(name = "from_name", length = 300, updatable = false)
    private String fromName;

    @Column(length = 1000, updatable = false)
    private String subject;

    @Column(name = "sent_at", updatable = false)
    private Instant sentAt;

    @Column(name = "fetched_at", nullable = false, updatable = false)
    private Instant fetchedAt;

    @Basic(fetch = FetchType.LAZY)
    @Column(nullable = false, updatable = false)
    private byte[] raw;

    @Column(name = "attachment_names", length = 2000, updatable = false)
    private String attachmentNames;

    @Column(length = 40)
    private String handler;

    @Column(name = "processed_at")
    private Instant processedAt;

    @Column(length = MAX_ERROR_LENGTH)
    private String error;

    protected InboundMail() {
    }

    public InboundMail(String mailbox, String messageId, String fromAddress, String fromName, String subject,
            Instant sentAt, byte[] raw, String attachmentNames) {
        this.mailbox = mailbox;
        this.messageId = messageId;
        this.fromAddress = truncate(fromAddress, 320);
        this.fromName = truncate(fromName, 300);
        this.subject = truncate(subject, 1000);
        this.sentAt = sentAt;
        this.raw = raw;
        this.attachmentNames = truncate(attachmentNames, 2000);
        this.fetchedAt = Instant.now();
    }

    /** Wynik odczytu: moduł, który przyjął mail ({@code null} = żaden), albo błąd. */
    public void markProcessed(String handler, String error) {
        this.handler = handler;
        this.error = truncate(error, MAX_ERROR_LENGTH);
        this.processedAt = Instant.now();
    }

    private static String truncate(String value, int max) {
        return value == null || value.length() <= max ? value : value.substring(0, max);
    }

    public UUID getId() {
        return id;
    }

    public String getMailbox() {
        return mailbox;
    }

    public String getMessageId() {
        return messageId;
    }

    public String getFromAddress() {
        return fromAddress;
    }

    public String getFromName() {
        return fromName;
    }

    public String getSubject() {
        return subject;
    }

    public Instant getSentAt() {
        return sentAt;
    }

    public Instant getFetchedAt() {
        return fetchedAt;
    }

    public byte[] getRaw() {
        return raw;
    }

    public String getAttachmentNames() {
        return attachmentNames;
    }

    public String getHandler() {
        return handler;
    }

    public Instant getProcessedAt() {
        return processedAt;
    }

    public String getError() {
        return error;
    }
}
