package com.intermanage.backend.assistant.dto;

import java.util.List;

/**
 * Tabela przy odpowiedzi, zbudowana z wyniku narzędzia (nie z tekstu modelu). Komórki wiersza i sumy idą w kolejności
 * kolumn: tekst, liczba, dzień RRRR-MM-DD albo {@code null}. {@code total} pusty = bez wiersza sumy.
 */
public record AssistantTable(String title, List<Column> columns, List<Row> rows, List<Object> total) {

    /** Jak pokazać komórkę. {@code PRICE}: cena zakupu z dalszymi miejscami, {@code MONTH}: pierwszy dzień miesiąca. */
    public enum Kind {
        TEXT, DATE, MONTH, MONEY, PRICE, QUANTITY, PERCENT
    }

    public record Column(String label, Kind kind) {
    }

    /** {@code itm8}: artykuł wiersza (otwiera jego kartę), pusty przy dniach i dostawach. */
    public record Row(String itm8, List<Object> cells) {
    }
}
