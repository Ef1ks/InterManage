package com.intermanage.backend.stocktransfer.dto;

import jakarta.validation.constraints.NotNull;

/** Co osoba zobaczyła w Mercalys przy parze, o której makro nic nie wie. */
public record StockTransferResolveRequest(@NotNull(message = "Podaj, czy stan jest przeniesiony") Boolean moved) {
}
