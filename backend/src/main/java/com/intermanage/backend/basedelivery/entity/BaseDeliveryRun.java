package com.intermanage.backend.basedelivery.entity;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.annotations.UuidGenerator;
import org.hibernate.type.SqlTypes;

import com.intermanage.backend.auth.entity.AppUser;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * „Wprowadź całą dostawę” z bazy (V258): makra po kolei na komputerze sklepu (zbierz brakujące ITM8, uzupełnij ITM8,
 * integracja bonów z bonami Excel, zakończenie dostaw), a po integracji serwer sam liczy różnice. Etap ({@code stage})
 * to makro, które trwa albo na którym przebieg stanął; {@code jobId} to jego zlecenie.
 */
@Entity
@Table(name = "base_delivery_runs")
public class BaseDeliveryRun {

    /**
     * ARTICLES: czeka na makro, które wczyta CADBEZP nowych artykułów; CARDS: kaucje i Przejście na kasy na kartach
     * artykułów; NOTE_FILE: czeka, aż agent zapisze plik dostawy (w Obsłudze BL bazy nie było bonu).
     */
    public enum Stage {
        ARTICLES, CARDS, COLLECT, NOTE_FILE, APPLY, RECEIVE, CLOSE, DONE
    }

    /** RUNNING: trwa makro; STOPPED: różnice albo braki do sprawdzenia; FAILED: makro skończyło się błędem. */
    public enum Status {
        RUNNING, STOPPED, FAILED, DONE
    }

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @Column(name = "store_id", nullable = false, updatable = false)
    private UUID storeId;

    @Column(name = "delivery_id", nullable = false, updatable = false)
    private UUID deliveryId;

    @Column(name = "bon_number", nullable = false, length = 20, updatable = false)
    private String bonNumber;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Stage stage;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20)
    private Status status;

    @Column(name = "job_id")
    private UUID jobId;

    @Column
    private String message;

    @Column
    private String differences;

    @Column(name = "meat_prices", nullable = false)
    private int meatPrices;

    @Column(name = "meat_promo", nullable = false)
    private int meatPromo;

    @Column(nullable = false)
    private int vegetables;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "started_by", updatable = false)
    private AppUser startedBy;

    /** Przebieg z automatu (bon pobrany w tle), bez osoby. */
    @Column(nullable = false, updatable = false)
    private boolean auto;

    @JdbcTypeCode(SqlTypes.ARRAY)
    @Column(name = "waiting_files", nullable = false, columnDefinition = "uuid[]")
    private List<UUID> waitingFiles = new ArrayList<>();

    @Column(name = "note_files_sent", nullable = false)
    private boolean noteFilesSent;

    @Column(name = "started_at", nullable = false, updatable = false)
    private Instant startedAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    protected BaseDeliveryRun() {
    }

    public BaseDeliveryRun(UUID storeId, UUID deliveryId, String bonNumber, AppUser startedBy, boolean auto) {
        this.storeId = storeId;
        this.deliveryId = deliveryId;
        this.bonNumber = bonNumber;
        this.startedBy = startedBy;
        this.auto = auto;
        this.stage = Stage.COLLECT;
        this.status = Status.RUNNING;
    }

    @PrePersist
    void prePersist() {
        startedAt = Instant.now();
        updatedAt = startedAt;
    }

    /** Mięso i warzywa z chwili startu (tylko pierwszy przebieg dostawy). */
    public void prices(int meatPrices, int meatPromo, int vegetables) {
        this.meatPrices = meatPrices;
        this.meatPromo = meatPromo;
        this.vegetables = vegetables;
    }

    /** Kolejne makro przebiegu (także wznowienie po błędzie). */
    public void running(Stage stage, UUID jobId, String message) {
        this.stage = stage;
        this.jobId = jobId;
        this.waitingFiles = new ArrayList<>();
        this.status = Status.RUNNING;
        this.message = message;
        this.differences = null;
        this.updatedAt = Instant.now();
        this.finishedAt = null;
    }

    /** Etap bez makra przebiegu: czeka na pliki z kolejki agenta (wczytanie CADBEZP albo zapis pliku dostawy). */
    public void waiting(Stage stage, List<UUID> files, String message) {
        running(stage, null, message);
        this.waitingFiles = new ArrayList<>(files);
        if (stage == Stage.NOTE_FILE) {
            this.noteFilesSent = true;
        }
    }

    /** Plik, na który przebieg czekał, jest gotowy; zwraca, czy czeka jeszcze na inne. */
    public boolean fileReady(UUID file) {
        List<UUID> left = new ArrayList<>(waitingFiles);
        left.remove(file);
        this.waitingFiles = left;
        this.updatedAt = Instant.now();
        return !left.isEmpty();
    }

    /** Różnice albo braki: dalej decyduje człowiek w oknie „Wprowadź dostawę”. */
    public void stopped(String message, String differences) {
        this.status = Status.STOPPED;
        this.message = message;
        this.differences = differences;
        this.updatedAt = Instant.now();
    }

    public void failed(String message) {
        this.status = Status.FAILED;
        this.message = message;
        this.updatedAt = Instant.now();
    }

    public void done(String message) {
        this.stage = Stage.DONE;
        this.status = Status.DONE;
        this.message = message;
        this.updatedAt = Instant.now();
        this.finishedAt = updatedAt;
    }

    public UUID getId() {
        return id;
    }

    public UUID getStoreId() {
        return storeId;
    }

    public UUID getDeliveryId() {
        return deliveryId;
    }

    public String getBonNumber() {
        return bonNumber;
    }

    public Stage getStage() {
        return stage;
    }

    public Status getStatus() {
        return status;
    }

    public UUID getJobId() {
        return jobId;
    }

    public String getMessage() {
        return message;
    }

    public String getDifferences() {
        return differences;
    }

    public int getMeatPrices() {
        return meatPrices;
    }

    public int getMeatPromo() {
        return meatPromo;
    }

    public int getVegetables() {
        return vegetables;
    }

    public AppUser getStartedBy() {
        return startedBy;
    }

    public boolean isAuto() {
        return auto;
    }

    public List<UUID> getWaitingFiles() {
        return waitingFiles;
    }

    public boolean isNoteFilesSent() {
        return noteFilesSent;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }
}
