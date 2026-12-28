package com.intermanage.backend.collector.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.collector.entity.CollectorFile;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Inwentaryzacje i zamówienia z kolektora w historii. */
public final class CollectorFileDtos {

    private CollectorFileDtos() {
    }

    /** Skąd jest pozycja: z list kolektora, z tabeli (wprowadzanie danych, Protokoły) albo z przeliczeń warzyw. */
    public enum Source {
        COLLECTOR, TABLE, PRODUCE_RECOUNT
    }

    /** Czy wgrany plik inwentaryzacji wolno wczytać jeszcze raz: tak, po sprawdzeniu w Mercalys, nie. */
    public enum Again {
        ALLOWED, CONFIRM, BLOCKED
    }

    /**
     * Wczytanie inwentaryzacji do Mercalys: ostatnie makro pliku ({@code status} jak w makrach sklepu; bez makra
     * wszystko puste, plik tylko zapisano w folderze sklepu).
     */
    public record Load(UUID jobId, String status, String message, Again again) {
    }

    /**
     * {@code lineCount}: artykułów w pliku; {@code skipped}: pominiętych przy tworzeniu (bez EAN-u, ujemna ilość);
     * {@code lists}: nazwy list z kolektora, z których powstał; {@code load}: tylko przy wgranej inwentaryzacji.
     */
    public record Response(UUID id, CollectorFile.Kind kind, CollectorFile.Status status, Source source, String note,
            String fileName, Instant createdAt, String createdBy, Instant loadedAt, String loadedBy, long lineCount,
            List<String> lists, Load load) {
    }

    public record Created(Response file, int skipped) {
    }

    /**
     * Nowa pozycja historii z list kolektora. Inwentaryzacja bierze ilości z list, zamówienie z {@code lines}
     * (kartony poprawione w oknie). Plik powstaje osobno ({@code /file}), a zapisanie go potwierdza {@code /loaded}.
     */
    public record CreateRequest(@NotNull CollectorFile.Kind kind, List<UUID> listIds,
            @Size(max = 200) String note, List<@Valid OrderLine> lines,
            @Size(max = 5000) List<@Valid Item> items) {
    }

    /**
     * Artykuł inwentaryzacji spoza listy kolektora (tabela wprowadzania danych albo Protokołów): bez list
     * ({@code listIds} puste) inwentaryzacja bierze ilości stąd.
     */
    public record Item(String itm8, @NotNull String ean, @NotNull String name, String brand,
            @NotNull BigDecimal quantity) {
    }

    /** Kartony zamówienia. */
    public record OrderLine(@NotNull String ean, @NotNull BigDecimal quantity) {
    }

    /**
     * Wczytanie inwentaryzacji makrem; {@code copies} 0 = bez wydruku, {@code confirmed}: osoba sprawdziła w Mercalys,
     * że pliku tam nie ma.
     */
    public record LoadRequest(@Min(0) @Max(9) int copies, UUID agentId, boolean confirmed) {
    }

    public record LoadedRequest(@NotNull @Size(min = 1, max = 200) String fileName) {
    }
}
