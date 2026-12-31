package com.intermanage.backend.leaflet.entity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.store.entity.Store;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Wgrana gazetka (opis w V75__promo_leaflets.sql). Ponowne wgranie gazetki o tym samym roku i tygodniu daje
 * poprzedniemu wpisowi znacznik {@code replacedAt}.
 */
@Entity
@Table(name = "promo_leaflets")
public class PromoLeaflet {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false, updatable = false)
    private Store store;

    @Column(nullable = false, updatable = false)
    private short year;

    @Column(nullable = false, updatable = false)
    private short week;

    @Column(name = "file_name", nullable = false, updatable = false)
    private String fileName;

    @Column(name = "line_count", nullable = false, updatable = false)
    private int lineCount;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "uploaded_by", updatable = false)
    private AppUser uploadedBy;

    @Column(name = "uploaded_at", nullable = false, updatable = false)
    private Instant uploadedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "replaced_by")
    private AppUser replacedBy;

    @Column(name = "replaced_at")
    private Instant replacedAt;

    /** Plik „UTRZYMYWANIE CEN” pobrany z portalu przez agenta sklepu (bez osoby). */
    @Column(name = "from_portal", nullable = false, updatable = false)
    private boolean fromPortal;

    /** Pierwsze otwarcie gazetki z portalu przez kogoś z {@code DATA_ENTRY:EDIT}; do tego czasu jest nowa. */
    @Column(name = "seen_at")
    private Instant seenAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "seen_by")
    private AppUser seenBy;

    @OneToMany(mappedBy = "leaflet", cascade = CascadeType.PERSIST)
    @OrderBy("lineNo")
    private List<PromoLeafletLine> lines = new ArrayList<>();

    protected PromoLeaflet() {
    }

    public PromoLeaflet(Store store, int year, int week, String fileName, AppUser by) {
        this.store = store;
        this.year = (short) year;
        this.week = (short) week;
        this.fileName = fileName;
        this.uploadedBy = by;
        this.fromPortal = by == null;
    }

    @PrePersist
    void onCreate() {
        uploadedAt = Instant.now();
    }

    public void addLine(PromoLeafletLine line) {
        lines.add(line);
        lineCount = lines.size();
    }

    public void replace(AppUser by) {
        replacedAt = Instant.now();
        replacedBy = by;
    }

    /** Oznacza gazetkę z portalu jako przejrzaną; zwraca {@code false}, gdy już była (albo nie jest z portalu). */
    public boolean markSeen(AppUser by) {
        if (!isFresh()) {
            return false;
        }
        seenAt = Instant.now();
        seenBy = by;
        return true;
    }

    /** Nowa z portalu: nikt z edytujących jej jeszcze nie otworzył. */
    public boolean isFresh() {
        return fromPortal && seenAt == null;
    }

    public boolean isFromPortal() {
        return fromPortal;
    }

    public AppUser getSeenBy() {
        return seenBy;
    }

    public UUID getId() {
        return id;
    }

    public Store getStore() {
        return store;
    }

    public int getYear() {
        return year;
    }

    public int getWeek() {
        return week;
    }

    public String getFileName() {
        return fileName;
    }

    public int getLineCount() {
        return lineCount;
    }

    public AppUser getUploadedBy() {
        return uploadedBy;
    }

    public Instant getUploadedAt() {
        return uploadedAt;
    }

    public List<PromoLeafletLine> getLines() {
        return lines;
    }
}
