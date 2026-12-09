package com.intermanage.backend.plucard.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.plucard.entity.PluPriorityRun;

/**
 * Artykuły rejonów {@code regions} (32 i 33) bez kodu PLU na EAN-ie priorytetowym według najnowszego raportu kartoteki.
 * {@code catalogGeneratedAt} puste = brak raportu kartoteki. {@code total}: artykuły rejonów w raporcie,
 * {@code withPlu}: z kodem PLU, {@code unknown}: bez wartości, bo raport był bez kolumny PLU. {@code automatic}: po
 * aktualizacji danych PLU zakłada komputer sklepu.
 */
public record PluPriorityReport(List<String> regions, LocalDateTime catalogGeneratedAt, int total, int withPlu,
        int unknown, boolean automatic, List<Item> items) {

    /** {@code FAILED}: zlecono, ale makro pominęło artykuł albo nowszy raport kartoteki dalej nie ma PLU. */
    public enum Status {
        TODO, WAITING, FAILED
    }

    /**
     * Artykuł bez PLU na EAN-ie priorytetowym {@code ean}. {@code otherEans}: inne kody wagi artykułu (multikody), na
     * których makro szuka starego PLU. {@code manual}: powód, dla którego makro tego nie zrobi (EAN priorytetowy nie
     * jest kodem wagi), puste = do makra.
     */
    public record Item(String itm8, String ean, String name, String brand, String nomenclature, String subfamilyCode,
            boolean active, BigDecimal stock, BigDecimal salePrice, List<String> otherEans, String manual,
            Status status, Run run) {
    }

    /** Ostatnie zlecenie; {@code failure}: dlaczego makro pominęło artykuł. */
    public record Run(UUID id, PluPriorityRun.Source source, Instant createdAt, String createdBy, String failure) {
    }

    /** Zlecenie: makro do schowka (puste przy ręcznym oznaczeniu) i zapisane wpisy (do „Cofnij”). */
    public record RunResult(String macro, List<UUID> runIds, PluPriorityReport report) {
    }
}
