package com.intermanage.backend.stocktransfer.dto;

import java.util.List;
import java.util.UUID;

/**
 * Zlecenie przeniesienia stanów. {@code status}: {@code WAITING} (makro w kolejce), {@code RUNNING}, {@code DONE},
 * {@code CHECK} (makro stanęło przy potwierdzaniu: osoba sprawdza w Mercalys pary {@code UNKNOWN}), {@code FAILED}
 * (powód w {@code failure}, „Ponów” bierze tylko nieprzeniesione pary), {@code CANCELLED}.
 */
public record StockTransferResponse(UUID id, String status, String failure, List<Line> lines, String computer,
        Integer queuePosition) {

    /** {@code state}: {@code PENDING}, {@code DONE}, {@code NOT_DONE} albo {@code UNKNOWN}. */
    public record Line(UUID id, UUID proposalId, String state) {
    }
}
