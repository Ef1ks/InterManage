package com.intermanage.backend.mea.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;

/**
 * Pozycja listy MEA z portalu: numer, nazwa (opis), okres promocji, okno rezerwacji, czy zamówienie złożono
 * ({@code ordered}: rezerwacja sklepu w portalu różna od 0) i liczba pozycji formularza ({@code positions}, null w
 * archiwum ze starego API). {@code athos*}: najnowsza wysyłka zamówienia tego
 * MEA z ATHOS z dziennika Histo.Log (data, pozycje, kartony), pusta bez wysyłki albo bez odczytanego dziennika.
 * {@code order*}: najnowsze zamówienie zapisane do ATHOS z aplikacji (plik R… w folderze comrnis).
 */
public record MeaItem(
        String number,
        String name,
        LocalDate promoFrom,
        LocalDate promoTo,
        LocalDate reservationFrom,
        LocalDate reservationTo,
        boolean ordered,
        MeaTab tab,
        Integer positions,
        LocalDateTime athosSentAt,
        Integer athosPositions,
        Integer athosColis,
        Instant orderSavedAt,
        Integer orderColis) {
}
