package com.intermanage.backend.stocktransfer.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

/**
 * Zlecenie przeniesienia stanów. {@code status}: {@code WAITING} (makro w kolejce), {@code RUNNING}, {@code DONE},
 * {@code CHECK} (makro stanęło przy potwierdzaniu: osoba sprawdza w Mercalys pary {@code UNKNOWN}), {@code FAILED}
 * (powód w {@code failure}, „Ponów” bierze tylko nieprzeniesione pary), {@code CANCELLED}.
 */
public record StockTransferResponse(UUID id, String status, String failure, List<Line> lines, String computer,
        Integer queuePosition) {

    /**
     * {@code state}: {@code PENDING}, {@code DONE}, {@code NOT_DONE} albo {@code UNKNOWN}. {@code from} i {@code to}:
     * co naprawdę zlecono (osoba mogła w propozycji wybrać inny artykuł albo ilość).
     */
    public record Line(UUID id, UUID proposalId, String state, Item from, List<Item> to) {
    }

    public record Item(String itm8, String ean, String name, BigDecimal quantity) {
    }
}
