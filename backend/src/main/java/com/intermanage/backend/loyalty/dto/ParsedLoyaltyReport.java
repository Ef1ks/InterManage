package com.intermanage.backend.loyalty.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Raport wierności z portalu: numer sklepu z nagłówka, okres (narastająco od początku roku), format wierności, data,
 * do której są obroty FIFO, okres do uzupełnienia sprzedażą sklepu, mnożnik całości i wiersze (rejony i sumy
 * departamentów, w kolejności z pliku).
 */
public record ParsedLoyaltyReport(String storeNumber, LocalDate periodFrom, LocalDate periodTo, String loyaltyFormat,
        LocalDate fifoUntil, LocalDate fillFrom, LocalDate fillTo, BigDecimal totalMultiplier, List<Line> lines) {

    public enum Kind {
        REGION,
        DEPARTMENT
    }

    /** Wiersz raportu; {@code code} tylko przy rejonie (np. „01”, „50-57,63,64”). */
    public record Line(Kind kind, String code, String name, String department, BigDecimal basePurchase,
            BigDecimal dddPurchase, BigDecimal fifoSales, BigDecimal fillSales, BigDecimal loyaltyIndex,
            BigDecimal multiplier, BigDecimal promoShare) {
    }
}
