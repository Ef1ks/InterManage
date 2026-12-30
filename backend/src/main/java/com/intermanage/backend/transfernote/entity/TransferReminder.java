package com.intermanage.backend.transfernote.entity;

import java.time.Instant;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** Wysłane przypomnienie o MM, która czeka za długo (opis kolumn w V335). */
@Entity
@Table(name = "transfer_reminders")
public class TransferReminder {

    /** Na co czeka MM. Nazwa stałej trafia do bazy. */
    public enum Stage {
        /** Magazynier ma przeliczyć towar. */
        COUNT,
        /** Przeliczoną MM trzeba przyjąć na komputerze. */
        ENTER,
        /** Sklep wydający ma wprowadzić różnice. */
        DIFFERENCE,
        /** Przyjęcie bez wydania: trzeba wskazać wydanie albo skorygować przyjęcie. */
        PAIR,
        /** MM z Mercalys bez wskazanego sklepu. */
        STORE
    }

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "subject_id", nullable = false, updatable = false)
    private UUID subjectId;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private Stage stage;

    @Column(nullable = false, updatable = false)
    private Instant since;

    @Column(nullable = false, updatable = false)
    private int hours;

    @Column(name = "sent_at", nullable = false, updatable = false)
    private Instant sentAt;

    protected TransferReminder() {
    }

    public TransferReminder(UUID subjectId, Stage stage, Instant since, int hours) {
        this.subjectId = subjectId;
        this.stage = stage;
        this.since = since;
        this.hours = hours;
        this.sentAt = Instant.now();
    }

    public UUID getSubjectId() {
        return subjectId;
    }

    public Stage getStage() {
        return stage;
    }

    public Instant getSince() {
        return since;
    }

    public int getHours() {
        return hours;
    }
}
