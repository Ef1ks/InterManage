package com.intermanage.backend.intake.dto;

import java.util.UUID;

/** Ręczne przypięcie faktury KSeF do dostawy; {@code invoiceId} pusty odpina fakturę. */
public record InvoiceLinkRequest(UUID invoiceId) {
}
