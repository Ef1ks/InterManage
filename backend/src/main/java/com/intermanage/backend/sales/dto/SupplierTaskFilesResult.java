package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Pliki zakupów dla dostawców z listy zadań, którzy mieli zakup w okresie. Gdy {@code questions} nie jest puste, pliki
 * czekają na odpowiedzi ({@code files} puste, {@code archive} null).
 *
 * @param archive  wszystkie pliki w jednym ZIP (Base64)
 * @param excluded zakup w nomenklaturze z odpowiedzią „nie liczyć”
 */
public record SupplierTaskFilesResult(int year, Integer month, List<File> files, BigDecimal total, String archiveName,
        String archive, List<Question> questions, List<Excluded> excluded) {

    /** Plik jednego dostawcy ({@code content} w Base64). */
    public record File(String supplierNumber, String supplierName, String fileName, String content, List<Row> rows,
            BigDecimal total) {
    }

    /** Wiersz pliku: zadanie i 12 miesięcy ({@code null} = pusta komórka). */
    public record Row(String taskName, List<BigDecimal> months, BigDecimal total) {
    }

    /** Zadanie, do którego można doliczyć zakup. */
    public record Target(String supplierNumber, String taskName) {
    }

    /**
     * Zakup dostawcy w nomenklaturze, której lista nie przypisuje do jednego zadania. {@code suggestion}: jedyne zadanie
     * dostawcy albo {@code null}, gdy ma ich kilka.
     */
    public record Question(String nip, String supplierName, String code, String codeName, BigDecimal amount,
            List<Target> targets, Target suggestion) {
    }

    public record Excluded(String supplierName, String code, String codeName, BigDecimal amount) {
    }
}
