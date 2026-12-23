package com.intermanage.backend.produceorder.entity;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;
import org.springframework.data.domain.Persistable;

import com.intermanage.backend.produceorder.component.DeliveryDays;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.PostLoad;
import jakarta.persistence.PostPersist;
import jakarta.persistence.Table;
import jakarta.persistence.Transient;

/**
 * Formularz zamówienia z listy IMC w SOWA, wspólny dla wszystkich sklepów: zapowiedź gazetki warzyw albo stała oferta
 * tygodniowa (sałaty, zioła), która nie jest promocją.
 * Artykuły są w PDF-ie ({@link ProduceLeafletLine}); {@code readAt} puste = PDF jeszcze nieodczytany.
 */
@Entity
@Table(name = "produce_leaflet_forms")
public class ProduceLeafletForm implements Persistable<UUID> {

    private static final int MAX_TITLE = 400;

    @Id
    private UUID id;

    /** Numer i skrót tytułu: formularz ze zmienionym tytułem (datami) jest nowy. */
    @Column(name = "source_key", nullable = false, length = 60, updatable = false)
    private String sourceKey;

    @Column(name = "portal_number", nullable = false, updatable = false)
    private int portalNumber;

    @Column(nullable = false, length = MAX_TITLE, updatable = false)
    private String title;

    /** Gazetka; bez tego to stała oferta, która nie podnosi prognozy. */
    @Column(nullable = false, updatable = false)
    private boolean promotional;

    @Column(name = "valid_from", nullable = false, updatable = false)
    private LocalDate validFrom;

    @Column(name = "valid_to", nullable = false, updatable = false)
    private LocalDate validTo;

    @Column(name = "order_until")
    private LocalDateTime orderUntil;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "deliveries", nullable = false, columnDefinition = "date[]")
    private List<LocalDate> dispatches;

    @Column(name = "first_seen_at", nullable = false, updatable = false)
    private Instant firstSeenAt;

    @Column(name = "last_seen_at", nullable = false)
    private Instant lastSeenAt;

    @Column(name = "read_at")
    private Instant readAt;

    /** Czy odczyt szukał korekt ceny bazowej; formularze sprzed V315 sprawdzamy drugi raz. */
    @Column(name = "corrections_checked", nullable = false)
    private boolean correctionsChecked;

    @Column(name = "replaced_at")
    private Instant replacedAt;

    @Transient
    private boolean fresh;

    protected ProduceLeafletForm() {
    }

    public ProduceLeafletForm(String sourceKey, int portalNumber, String title, boolean promotional,
            LocalDate validFrom, LocalDate validTo) {
        this.id = UUID.randomUUID();
        this.sourceKey = sourceKey;
        this.portalNumber = portalNumber;
        this.title = title.length() > MAX_TITLE ? title.substring(0, MAX_TITLE) : title;
        this.promotional = promotional;
        this.validFrom = validFrom;
        this.validTo = validTo;
        this.firstSeenAt = Instant.now();
        this.fresh = true;
    }

    /** Formularz widać na liście; termin zamówienia i rozrzuty bywają zmieniane bez zmiany tytułu. */
    public void seen(LocalDateTime orderUntil, List<LocalDate> dispatches) {
        this.orderUntil = orderUntil;
        this.dispatches = List.copyOf(dispatches);
        this.lastSeenAt = Instant.now();
        this.replacedAt = null;
    }

    public void read() {
        this.readAt = Instant.now();
        this.correctionsChecked = true;
    }

    public void correctionsChecked() {
        this.correctionsChecked = true;
    }

    /** Ten sam numer ma na liście nowy tytuł. */
    public void replace() {
        this.replacedAt = Instant.now();
    }

    @Override
    public UUID getId() {
        return id;
    }

    /** Id nadajemy sami, więc bez tego zapis zaczynałby się od zapytania. */
    @Override
    public boolean isNew() {
        return fresh;
    }

    @PostLoad
    @PostPersist
    void saved() {
        fresh = false;
    }

    public String getSourceKey() {
        return sourceKey;
    }

    public int getPortalNumber() {
        return portalNumber;
    }

    public String getTitle() {
        return title;
    }

    public LocalDate getValidFrom() {
        return validFrom;
    }

    public LocalDate getValidTo() {
        return validTo;
    }

    public LocalDateTime getOrderUntil() {
        return orderUntil;
    }

    public boolean isPromotional() {
        return promotional;
    }

    /** Dni, w których towar jest w sklepie: dzień po każdym rozrzucie. */
    public List<LocalDate> getDeliveries() {
        return dispatches.stream().sorted().map(DeliveryDays::ofDispatch).toList();
    }

    public Instant getLastSeenAt() {
        return lastSeenAt;
    }

    public Instant getReadAt() {
        return readAt;
    }

    /** Odczytany, zanim odczyt znał korekty ceny bazowej. */
    public boolean needsCorrections() {
        return readAt != null && !correctionsChecked;
    }
}
