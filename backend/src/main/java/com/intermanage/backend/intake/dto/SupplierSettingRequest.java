package com.intermanage.backend.intake.dto;

/**
 * Ustawienia dostawcy w automacie przyjęć: {@code autoEntry} = wprowadzanie bez akceptacji, {@code invoiceDeliveries} =
 * dostawy z samych faktur KSeF (piekarnia) z cenami w Kontroli cen zakupów świeżych. Puste pole = bez zmiany.
 */
public record SupplierSettingRequest(Boolean autoEntry, Boolean invoiceDeliveries) {
}
