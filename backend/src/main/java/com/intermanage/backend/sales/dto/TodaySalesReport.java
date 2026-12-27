package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

/**
 * Sprzedaż trwającego dnia po nomenklaturze: rejony, rodziny, podrodziny. {@code previousDay} to ten sam dzień tygodnia
 * tydzień wcześniej, cały, więc porównuje się udział w obrocie, a nie kwotę. {@code day} puste = jeszcze nic nie pobrano.
 */
public record TodaySalesReport(LocalDate day, LocalDateTime generatedAt, LocalDate previousDay,
        boolean previousAvailable, Line total, List<Line> regions) {

    /** {@code share} i {@code previousShare}: procent obrotu sklepu; {@code previousShare} puste = bez porównania. */
    public record Line(String code, String name, BigDecimal quantity, BigDecimal gross, BigDecimal marginValue,
            BigDecimal marginPercent, BigDecimal share, BigDecimal previousGross, BigDecimal previousShare,
            List<Line> children) {
    }

    public record Article(String itm8, String ean, String name, BigDecimal quantity, BigDecimal gross,
            BigDecimal marginValue, BigDecimal marginPercent, BigDecimal share, BigDecimal previousGross,
            BigDecimal previousShare) {
    }
}
