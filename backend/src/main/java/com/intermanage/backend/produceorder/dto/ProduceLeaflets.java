package com.intermanage.backend.produceorder.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Warzywa i owoce z formularzy zamówień IMC w SOWA (wspólne dla sklepów): z gazetek i ze stałej oferty tygodniowej.
 *
 * @param checkedAt kiedy ostatnio widzieliśmy listę IMC; {@code null} = jeszcze jej nie pobrano
 * @param kinds     rodzaje kalendarza do ręcznego wyboru
 */
public record ProduceLeaflets(Instant checkedAt, Check check, List<Form> forms, List<Kind> kinds) {

    /** Pobieranie listy z SOWA: czy trwa, kiedy się skończyło i dlaczego ostatnie się nie udało. */
    public record Check(boolean running, Instant finishedAt, String error) {
    }

    /**
     * Formularz: gazetka ({@code promotional}) albo stała oferta. {@code read} = PDF odczytany, inaczej {@code lines} są
     * puste. {@code deliveries} to dni, w których towar jest w sklepie, czyli dzień po każdym rozrzucie.
     */
    public record Form(UUID id, int number, String title, boolean promotional, LocalDate validFrom, LocalDate validTo,
            LocalDateTime orderUntil, List<LocalDate> deliveries, boolean read, List<Line> lines) {
    }

    /**
     * Artykuł z formularza: {@code code} to przyszły kod centrali, {@code articles} nazwy naszych artykułów uznanych za
     * ten sam towar (puste = u nas nowy), {@code kindId} puste = nie wpływa na propozycję. {@code correctedBasePrice}:
     * cena zakupu po korekcie zapowiedzianej w formularzu, {@code note}: uwaga formularza do artykułu.
     */
    public record Line(UUID id, String code, String name, String pack, BigDecimal basePrice,
            BigDecimal correctedBasePrice, BigDecimal salePrice, BigDecimal cardPrice, String shelfCode, String note,
            UUID kindId, String kindName, List<String> articles, boolean edited) {
    }

    /** Ile zamówić w tym sklepie, osobno od listy, bo liczy się dłużej. */
    public record Quantities(List<LineQuantities> lines) {
    }

    public record LineQuantities(UUID lineId, List<Quantity> deliveries) {
    }

    /**
     * Ilość na jedną dostawę, od {@code day} do {@code lastDay}.
     *
     * @param kilograms ilość w kg, inaczej w sztukach
     * @param estimate  artykułu jeszcze nie sprzedawaliśmy: dostaje tyle, co przeciętny artykuł rodzaju
     * @param otherForm ten sam artykuł na tę dostawę jest już policzony w formularzu o tym numerze; ilości wtedy nie ma
     */
    public record Quantity(LocalDate day, LocalDate lastDay, BigDecimal quantity, boolean kilograms, boolean estimate,
            Integer otherForm) {
    }

    public record Kind(UUID id, String name) {
    }

    /** {@code null} = artykuł nie wpływa na propozycję. */
    public record KindChange(UUID kindId) {
    }
}
