package com.intermanage.backend.stocktake.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Dane jednego raportu anomalii. {@code previous}: dzień poprzedniej inwentaryzacji, {@code day}: dzień liczenia (ruchy
 * liczą się od pierwszego włącznie do drugiego wyłącznie). {@code transfers}: wszystkie linie protokołów przeniesienia
 * z tego okresu. {@code everReceived}: artykuły przyjęte kiedykolwiek przed liczeniem.
 */
public record AnomalyFacts(String title, LocalDate day, LocalDate previous, List<Article> articles,
        List<Movement> movements, Map<String, Sale> sales, List<TransferLine> transfers, Set<String> everReceived) {

    /** {@code counted}: fałsz, gdy nikt go nie zeskanował (tylko w trwającej inwentaryzacji). */
    public record Article(String itm8, String ean, String name, String brand, String nomenclature, double counted,
            double stock, double difference, double value, String kind, double caseSize, boolean scanned) {
    }

    /** Linia dokumentu przy artykule; {@code quantity} ze znakiem: plus = przybyło na stanie. */
    public record Movement(String itm8, String type, LocalDate day, String number, String supplier,
            String supplierDocument, double quantity, double price) {
    }

    /** {@code sold}: między inwentaryzacjami, {@code after}: w dniach po liczeniu, {@code last}: ostatnia przed nim. */
    public record Sale(double sold, double after, LocalDate last) {
    }

    public record TransferLine(String number, LocalDate day, String itm8, String name, double quantity, double value) {
    }
}
