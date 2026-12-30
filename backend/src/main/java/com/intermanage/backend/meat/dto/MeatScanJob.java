package com.intermanage.backend.meat.dto;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Zdjęcie WZ w kolejce odczytu w tle.
 *
 * @param status        {@code READING} AI czyta, {@code DONE} gotowe do sprawdzenia, {@code FAILED} do ponowienia
 * @param pageCount     liczba zdjęć tego dokumentu
 * @param error         powód błędu odczytu
 * @param supplierName  rozpoznany dostawca, a bez niego nazwa z dokumentu (po odczycie)
 * @param duplicateId   ten dokument tego dostawcy jest już wprowadzony
 * @param dismissed     odrzucone z kolejki (odpowiedź na odrzucenie, do „Przywróć”)
 */
public record MeatScanJob(UUID scanId, String status, String contentType, int pageCount, Instant createdAt,
        String error, String supplierName, String documentNumber, LocalDate deliveryDate, int lineCount, UUID duplicateId,
        boolean dismissed) {
}
