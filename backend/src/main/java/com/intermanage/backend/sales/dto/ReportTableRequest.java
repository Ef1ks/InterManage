package com.intermanage.backend.sales.dto;

import java.util.List;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/**
 * Tabela raportu do Excela albo wydruku, tak jak na ekranie (po filtrach i wyszukiwaniu): przeglądarka podaje kolumny i
 * wiersze, serwer tylko składa plik i niczego nie czyta z bazy. Komórki to tekst; w kolumnach liczbowych liczba w
 * zapisie z kropką (np. {@code -12.5}), pusta komórka to {@code null}.
 */
public record ReportTableRequest(
        @NotBlank @Size(max = 200) String title,
        @Size(max = 20) List<@NotNull @Size(max = 500) String> notes,
        @NotNull @Size(min = 1, max = 80, message = "Od 1 do 80 kolumn") List<@Valid Column> columns,
        @NotNull @Size(max = 20000, message = "Najwyżej 20 000 wierszy") List<@NotNull List<@Size(max = 1000) String>> rows) {

    public enum Kind {
        /** Tekst bez zmian (EAN, ITM8 z zerami, nazwy, daty). */
        TEXT,
        /** Ilość: do trzech miejsc po przecinku, bez zbędnych zer. */
        NUMBER,
        /** Kwota z dwoma miejscami. */
        MONEY,
        /** Procent (np. marża 23,89). */
        PERCENT
    }

    /** {@code width}: szerokość w znakach, w Excelu wprost, w PDF-ie jako proporcja. */
    public record Column(
            @NotBlank @Size(max = 80) String header,
            @NotNull Kind kind,
            @NotNull @Min(3) @Max(80) Integer width) {
    }
}
