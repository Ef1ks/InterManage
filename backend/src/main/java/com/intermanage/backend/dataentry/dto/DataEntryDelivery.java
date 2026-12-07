package com.intermanage.backend.dataentry.dto;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.document.dto.LinkedKsefInvoice;

/**
 * Przyjęcie PZ otwierane z raportu we wprowadzaniu danych: jego faktury KSeF (przyjęcia i jego korekt od dostawcy,
 * tylko te, które konto może otworzyć) do wczytania do tabeli, a bez faktury linie bonu po korektach z artykułami
 * z kartoteki.
 */
public record DataEntryDelivery(
        UUID id,
        String number,
        LocalDate documentDate,
        String supplierCode,
        String supplierName,
        String supplierDocumentNumber,
        List<LinkedKsefInvoice> invoices,
        List<CorrectionDeliveryLine> lines) {
}
