package com.intermanage.backend.intake.dto;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Zdjęcie dokumentu po odczycie AI. {@code supplier}: dostawca z listy sklepu po NIP-ie (albo nazwie), {@code null}
 * bez trafienia; wtedy telefon podpowiada odczytaną nazwę i NIP. {@code readFailed}: odczyt się nie udał (brak
 * połączenia z modelem), zdjęcie i tak jest zapisane. {@code rotation}: o ile stopni w prawo obrócić zdjęcie, żeby
 * dało się czytać.
 */
public record DeliveryScanResponse(
        UUID photoId,
        String nip,
        String name,
        String documentNumber,
        LocalDate documentDate,
        DeliveryResponse.SupplierRef supplier,
        boolean readFailed,
        int rotation) {
}
