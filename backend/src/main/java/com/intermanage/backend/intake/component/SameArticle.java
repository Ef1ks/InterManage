package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.stream.Collectors;

/**
 * Ten sam artykuł w kilku pozycjach faktury (np. 10 szt. po 11,15 zł i 2 szt. po 0,01 zł z promocji): jedna pozycja z
 * sumą ilości i ceną średnią ważoną ilością, jak łączenie wierszy we Wprowadzaniu danych.
 */
public final class SameArticle {

    /** Jak w pliku XML faktury: program sklepu liczy wartość z ilości × ceny, więc ceny nie ucinamy do groszy. */
    private static final int PRICE_SCALE = 8;

    public record Part(BigDecimal quantity, BigDecimal unitNet) {
    }

    private SameArticle() {
    }

    /** Suma ilości i średnia cena; {@code null}, gdy brakuje ilości albo ceny lub wynik jest na minusie. */
    public static Part merge(List<Part> parts) {
        BigDecimal quantity = BigDecimal.ZERO;
        BigDecimal value = BigDecimal.ZERO;
        for (Part part : parts) {
            if (part.quantity() == null || part.unitNet() == null) {
                return null;
            }
            quantity = quantity.add(part.quantity());
            value = value.add(part.quantity().multiply(part.unitNet()));
        }
        if (quantity.signum() <= 0 || value.signum() < 0) {
            return null;
        }
        return new Part(quantity, atLeastGrosze(value.divide(quantity, PRICE_SCALE, RoundingMode.HALF_UP)));
    }

    /** Opis do podglądu: „Połączone pozycje faktury: 10 × 11,15 zł + 2 × 0,01 zł, cena zakupu średnia”. */
    public static String note(List<Part> parts) {
        return "Połączone pozycje faktury: " + parts.stream()
                .map(part -> text(part.quantity().stripTrailingZeros()) + " × "
                        + text(atLeastGrosze(part.unitNet().setScale(4, RoundingMode.HALF_UP))) + " zł")
                .collect(Collectors.joining(" + ")) + ", cena zakupu średnia";
    }

    private static BigDecimal atLeastGrosze(BigDecimal value) {
        BigDecimal stripped = value.stripTrailingZeros();
        return stripped.scale() < 2 ? stripped.setScale(2) : stripped;
    }

    private static String text(BigDecimal value) {
        return value.toPlainString().replace('.', ',');
    }
}
