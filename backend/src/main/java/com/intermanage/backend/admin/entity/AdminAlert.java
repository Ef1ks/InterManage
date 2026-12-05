package com.intermanage.backend.admin.entity;

import java.time.Instant;
import java.util.UUID;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

import com.intermanage.backend.common.component.UuidV7;

/**
 * Alert z wykrywania nieprawidłowości. Otwarty, dopóki właściciel nie oznaczy go jako sprawdzony; kolejne wykrycia tej
 * samej reguły i przedmiotu odświeżają go zamiast tworzyć nowy.
 */
@Entity
@Table(name = "admin_alerts")
public class AdminAlert {

    @Id
    private UUID id;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 40)
    private AlertRule rule;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, updatable = false, length = 10)
    private AlertSeverity severity;

    @Column(nullable = false, updatable = false, length = 200)
    private String subject;

    @Column(nullable = false, length = 300)
    private String title;

    @Column(columnDefinition = "text")
    private String detail;

    @Column(length = 500)
    private String link;

    @Column(name = "first_seen_at", nullable = false, updatable = false)
    private Instant firstSeenAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(nullable = false)
    private int occurrences;

    @Column(name = "notified_at")
    private Instant notifiedAt;

    @Column(name = "resolved_at")
    private Instant resolvedAt;

    @Column(name = "resolved_by")
    private UUID resolvedBy;

    protected AdminAlert() {
    }

    public AdminAlert(AlertRule rule, String subject, String title, String detail, String link, Instant now) {
        this.id = UuidV7.at(now);
        this.rule = rule;
        this.severity = rule.severity();
        this.subject = cut(subject, 200);
        this.title = cut(title, 300);
        this.detail = detail;
        this.link = cut(link, 500);
        this.firstSeenAt = now;
        this.lastSeenAt = now;
        this.occurrences = 1;
    }

    /** Ta sama nieprawidłowość wykryta znowu: nowy opis i czas. */
    public void seenAgain(String title, String detail, String link, Instant now) {
        this.title = cut(title, 300);
        this.detail = detail;
        this.link = cut(link, 500);
        this.lastSeenAt = now;
        this.occurrences++;
    }

    public void notified(Instant at) {
        this.notifiedAt = at;
    }

    public void resolve(UUID by, Instant at) {
        this.resolvedAt = at;
        this.resolvedBy = by;
    }

    public void reopen() {
        this.resolvedAt = null;
        this.resolvedBy = null;
    }

    public boolean isOpen() {
        return resolvedAt == null;
    }

    private static String cut(String text, int length) {
        return text == null || text.length() <= length ? text : text.substring(0, length - 1) + "…";
    }

    public UUID getId() {
        return id;
    }

    public AlertRule getRule() {
        return rule;
    }

    public AlertSeverity getSeverity() {
        return severity;
    }

    public String getSubject() {
        return subject;
    }

    public String getTitle() {
        return title;
    }

    public String getDetail() {
        return detail;
    }

    public String getLink() {
        return link;
    }

    public Instant getFirstSeenAt() {
        return firstSeenAt;
    }

    public Instant getLastSeenAt() {
        return lastSeenAt;
    }

    public int getOccurrences() {
        return occurrences;
    }

    public Instant getNotifiedAt() {
        return notifiedAt;
    }

    public Instant getResolvedAt() {
        return resolvedAt;
    }

    public UUID getResolvedBy() {
        return resolvedBy;
    }
}
