package com.intermanage.backend.intake.component;

import java.time.LocalDate;

/** Odczyt sprzedawcy i numeru ze zdjęcia dokumentu dostawy (WZ, faktura). */
public interface DeliveryDocumentReader {

    /** Czy serwer ma klucz do modelu; bez niego zdjęcie zapisuje się bez odczytu. */
    boolean available();

    Reading read(byte[] content, String contentType);

    /**
     * Pola, których nie widać na zdjęciu, są {@code null}. NIP same cyfry. {@code rotation}: o ile stopni w prawo
     * obrócić zdjęcie, żeby tekst był prosto (0, 90, 180, 270).
     */
    record Reading(String sellerNip, String sellerName, String documentNumber, LocalDate documentDate, int rotation) {
    }
}
