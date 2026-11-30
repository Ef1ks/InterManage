package com.intermanage.backend.meat.dto;

import java.util.UUID;

/** Własny numer dostawcy surowca w numerze partii. */
public record MeatSupplierNumberResponse(UUID supplierId, String supplierCode, String supplierName, int number) {
}
