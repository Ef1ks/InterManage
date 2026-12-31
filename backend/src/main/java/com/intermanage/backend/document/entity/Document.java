package com.intermanage.backend.document.entity;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

import org.hibernate.annotations.Formula;
import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.document.dto.DocumentLineRow;
import com.intermanage.backend.store.entity.Store;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Dokument magazynowy z raportu Wejścia/Wyjścia (przyjęcie, likwidacja, zwrot...). Kluczem jest typ i numer
 * wewnętrzny dokumentu w sklepie. Kolejne importy aktualizują nagłówek i linie; linii, których zabrakło
 * w nowym pliku, nie usuwamy.
 */
@Entity
@Table(name = "documents")
public class Document {

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false, updatable = false)
    private Store store;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10, updatable = false)
    private DocumentType type;

    @Column(nullable = false, length = 30, updatable = false)
    private String number;

    /** Długość numeru do sortowania: krótszy numer to mniejsza liczba ("9999" przed "10000"), patrz DocumentSearch. */
    @Formula("length(number)")
    private int numberLength;

    @Column(name = "document_date", nullable = false)
    private LocalDateTime documentDate;

    /** Wspólny dostawca wszystkich linii; {@code null}, gdy linie mają różnych (likwidacje, przeniesienia). */
    @Column(name = "supplier_code", length = 10)
    private String supplierCode;

    @Column(name = "supplier_name", length = 100)
    private String supplierName;

    /** Obowiązujący numer dokumentu dostawcy: z raportu albo poprawiony ręcznie. */
    @Column(name = "supplier_document_number", length = 60)
    private String supplierDocumentNumber;

    @Column(name = "report_supplier_document_number", length = 60)
    private String reportSupplierDocumentNumber;

    /** Ręczna poprawka numeru dokumentu dostawcy; dopóki jest, import nie zmienia obowiązującego numeru. */
    @Column(name = "supplier_document_number_edited_at")
    private Instant supplierDocumentNumberEditedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "supplier_document_number_edited_by")
    private AppUser supplierDocumentNumberEditedBy;

    /** Przyjęcie oznaczone jako błąd: nie ma go na listach ani w raportach, zostaje pod swoim adresem. */
    @Column(name = "error_marked_at")
    private Instant errorMarkedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "error_marked_by")
    private AppUser errorMarkedBy;

    @Column(name = "line_count", nullable = false)
    private int lineCount;

    @Column(name = "purchase_value", nullable = false, precision = 16, scale = 4)
    private BigDecimal purchaseValue = BigDecimal.ZERO;

    @Column(name = "sale_value_gross", nullable = false, precision = 16, scale = 4)
    private BigDecimal saleValueGross = BigDecimal.ZERO;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "first_import_id", nullable = false, updatable = false)
    private DocumentImport firstImport;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "last_import_id", nullable = false)
    private DocumentImport lastImport;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @OneToMany(mappedBy = "document", cascade = CascadeType.ALL)
    @OrderBy("lineNumber, itm8")
    private List<DocumentLine> lines = new ArrayList<>();

    protected Document() {
    }

    public Document(Store store, DocumentLineRow header, DocumentImport documentImport) {
        this.store = store;
        this.type = header.type();
        this.number = header.documentNumber();
        this.firstImport = documentImport;
        applyHeader(header, documentImport);
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
    }

    /**
     * Data i numer dokumentu dostawcy z nowego pliku; {@code true}, gdy coś się zmieniło. Na przyjęciu i korekcie
     * ({@link DocumentType#isPermanent}) oraz z raportu starszego niż ostatni tylko uzupełnia brakujący numer.
     * Starszy raport nie staje się też ostatnim importem dokumentu.
     */
    public boolean applyHeader(DocumentLineRow header, DocumentImport documentImport) {
        boolean known = lastImport != null;
        boolean onlyFill = known && (type.isPermanent() || isOlderReport(documentImport.getReportGeneratedAt()));
        if (!known || !isOlderReport(documentImport.getReportGeneratedAt())) {
            lastImport = documentImport;
        }
        if (onlyFill
                && (reportSupplierDocumentNumber != null || header.supplierDocumentNumber() == null)) {
            return false;
        }
        LocalDateTime date = onlyFill ? documentDate : header.documentDate();
        boolean changed = !date.equals(documentDate)
                || !Objects.equals(header.supplierDocumentNumber(), reportSupplierDocumentNumber);
        documentDate = date;
        reportSupplierDocumentNumber = header.supplierDocumentNumber();
        if (supplierDocumentNumberEditedAt == null) {
            supplierDocumentNumber = reportSupplierDocumentNumber;
        }
        if (changed) {
            updatedAt = Instant.now();
        }
        return changed;
    }

    /** Ręczna poprawka numeru dokumentu dostawcy ({@code null} = brak numeru); kolejne importy jej nie nadpiszą. */
    public void editSupplierDocumentNumber(String number, AppUser user) {
        supplierDocumentNumber = number;
        supplierDocumentNumberEditedAt = Instant.now();
        supplierDocumentNumberEditedBy = user;
    }

    /** Cofa ręczną poprawkę: obowiązuje znowu numer z raportu. */
    public void restoreReportSupplierDocumentNumber() {
        supplierDocumentNumber = reportSupplierDocumentNumber;
        supplierDocumentNumberEditedAt = null;
        supplierDocumentNumberEditedBy = null;
    }

    /**
     * Oznacza dokument jako błąd. Zmienia też {@code updatedAt}, więc zamknięty raport przyjęć dostaje zmianę
     * (przyjęcie wypada z niego), tak samo przy cofnięciu.
     */
    public void markAsError(AppUser user) {
        errorMarkedAt = Instant.now();
        errorMarkedBy = user;
        updatedAt = errorMarkedAt;
    }

    public void unmarkError() {
        errorMarkedAt = null;
        errorMarkedBy = null;
        updatedAt = Instant.now();
    }

    public boolean isMarkedAsError() {
        return errorMarkedAt != null;
    }

    /** Linia z pliku: nowa albo zaktualizowana. {@code true}, gdy coś się zmieniło. */
    public boolean applyLine(DocumentLineRow row, DocumentLine existing) {
        if (existing == null) {
            lines.add(new DocumentLine(this, row));
            updatedAt = Instant.now();
            return true;
        }
        boolean changed = existing.apply(row);
        if (changed) {
            updatedAt = Instant.now();
        }
        return changed;
    }

    /**
     * Zdejmuje z dokumentu linie przeniesione do {@code document_lines_replaced} (zabrakło ich w nowszym raporcie).
     * Same wiersze przenosi zapytanie w {@code DocumentRepository.replaceLines}.
     */
    public void dropReplacedLines(Collection<DocumentLine> replaced) {
        if (lines.removeAll(replaced)) {
            updatedAt = Instant.now();
        }
    }

    public LocalDateTime lastReportGeneratedAt() {
        return lastImport != null ? lastImport.getReportGeneratedAt() : null;
    }

    /** Czy raport wygenerowano przed ostatnim raportem z tym dokumentem (bez którejś daty nie wiadomo, więc nie). */
    public boolean isOlderReport(LocalDateTime generatedAt) {
        LocalDateTime last = lastReportGeneratedAt();
        return generatedAt != null && last != null && generatedAt.isBefore(last);
    }

    /** Kiedy wygenerowano raport, z którym dokument przyszedł pierwszy raz. */
    public LocalDateTime firstReportGeneratedAt() {
        return firstImport.getReportGeneratedAt();
    }

    /** Podsumowanie i wspólny dostawca ze wszystkich linii (także tych z wcześniejszych importów). */
    public void recalculateSummary() {
        lineCount = lines.size();
        purchaseValue = lines.stream().map(DocumentLine::getPurchaseValue).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        saleValueGross = lines.stream().map(DocumentLine::getSaleValueGross).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        boolean oneSupplier = lines.stream().map(DocumentLine::getSupplierCode).distinct().count() == 1;
        supplierCode = oneSupplier ? lines.getFirst().getSupplierCode() : null;
        supplierName = oneSupplier ? lines.getFirst().getSupplierName() : null;
    }

    /**
     * Numer bonu przyjęcia: numer wewnętrzny bez dwóch końcowych zer (999300 → 9993). Inne numery bez zmian
     * (jak {@code bonNumber} we froncie).
     */
    public String bonNumber() {
        return bonNumber(number);
    }

    public static String bonNumber(String number) {
        return number.matches("\\d{3,}00") ? number.substring(0, number.length() - 2) : number;
    }

    /**
     * Dokument, do którego przypina się korekty: przyjęcie albo ruch międzymagazynowy. Zwykły MM ma zakup z minusem,
     * a MM na plus to przyjęcie z innego sklepu albo poprawa błędnego ({@link #isCorrection}).
     */
    public boolean isCorrectable() {
        return type == DocumentType.PZ || (type == DocumentType.MM && purchaseValue.signum() <= 0);
    }

    /** Korekta przyjęcia (błędu sklepu, od dostawcy) albo MM na plus, który można przypiąć jako poprawę innego MM. */
    public boolean isCorrection() {
        return type.isDeliveryCorrection() || (type == DocumentType.MM && purchaseValue.signum() > 0);
    }

    public UUID getId() {
        return id;
    }

    public Store getStore() {
        return store;
    }

    public DocumentType getType() {
        return type;
    }

    public String getNumber() {
        return number;
    }

    public LocalDateTime getDocumentDate() {
        return documentDate;
    }

    public String getSupplierCode() {
        return supplierCode;
    }

    public String getSupplierName() {
        return supplierName;
    }

    public String getSupplierDocumentNumber() {
        return supplierDocumentNumber;
    }

    public String getReportSupplierDocumentNumber() {
        return reportSupplierDocumentNumber;
    }

    public Instant getSupplierDocumentNumberEditedAt() {
        return supplierDocumentNumberEditedAt;
    }

    public AppUser getSupplierDocumentNumberEditedBy() {
        return supplierDocumentNumberEditedBy;
    }

    public Instant getErrorMarkedAt() {
        return errorMarkedAt;
    }

    public AppUser getErrorMarkedBy() {
        return errorMarkedBy;
    }

    public int getLineCount() {
        return lineCount;
    }

    public BigDecimal getPurchaseValue() {
        return purchaseValue;
    }

    public BigDecimal getSaleValueGross() {
        return saleValueGross;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public List<DocumentLine> getLines() {
        return lines;
    }
}
