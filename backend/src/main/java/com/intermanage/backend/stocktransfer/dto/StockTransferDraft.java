package com.intermanage.backend.stocktransfer.dto;

import java.math.BigDecimal;
import java.util.List;

/**
 * Przeniesienie stanu do zatwierdzenia: {@code from} schodzi na minus, {@code to} dostaje plus. {@code others}: kolejne
 * artykuły na plusie w tym samym przesunięciu (gratisy; puste = zwykła para). {@code value}: wartość netto według
 * ostatniego zakupu {@code from}, {@code unitCost}: tyle wyjdzie średnio jednostka na plusie (dokładną wartość FIFO
 * przenosi Mercalys); puste = cena zakupu nieznana. {@code warnings}: co wygląda na pomyłkę.
 */
public record StockTransferDraft(Side from, Side to, List<Side> others, BigDecimal value, BigDecimal unitCost,
        List<String> warnings) {

    /** Propozycje zapisane w rozmowach przed gratisami nie mają {@code others}. */
    public StockTransferDraft {
        others = others == null ? List.of() : List.copyOf(others);
    }

    /** {@code quantity} dodatnia; {@code stock} z ostatniego raportu kartoteki; {@code purchasePrice} netto. */
    public record Side(String itm8, String ean, String name, String brand, String unit, BigDecimal stock,
            BigDecimal purchasePrice, BigDecimal quantity) {
    }
}
