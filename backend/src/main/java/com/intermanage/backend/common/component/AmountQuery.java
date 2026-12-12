package com.intermanage.backend.common.component;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Predicate;

/**
 * Kwota wpisana w wyszukiwarkę dokumentów i faktur: {@code 1234,56} (albo z kropką) to dokładnie ta kwota,
 * {@code 1234} to od 1234,00 do 1234,99. Porównanie bez znaku, więc korekta na minusie też się znajduje.
 */
public final class AmountQuery {

    private static final Pattern AMOUNT = Pattern.compile("-?\\d{1,10}([.,]\\d{1,2})?");

    /** Przedział kwoty z jednego słowa zapytania, granice włącznie. */
    public record Range(BigDecimal from, BigDecimal to) {
    }

    private AmountQuery() {
    }

    /** Przedział, gdy słowo wygląda jak kwota, inaczej {@code null}. */
    public static Range of(String word) {
        if (word == null || !AMOUNT.matcher(word).matches()) {
            return null;
        }
        BigDecimal value = new BigDecimal(word.replace(',', '.')).abs();
        boolean whole = word.indexOf(',') < 0 && word.indexOf('.') < 0;
        return new Range(value, whole ? value.add(new BigDecimal("0.99")) : value);
    }

    /** Któraś z kwot (bez znaku) leży w przedziale słowa. */
    @SafeVarargs
    public static Predicate matches(CriteriaBuilder cb, Range range, Expression<BigDecimal>... amounts) {
        List<Predicate> any = new ArrayList<>();
        for (Expression<BigDecimal> amount : amounts) {
            any.add(cb.between(cb.abs(amount), range.from(), range.to()));
        }
        return cb.or(any.toArray(Predicate[]::new));
    }

    /**
     * Kwota w przedziale [from, to] ze znakiem (granice włącznie, jedna wystarczy, odwrócone są zamieniane). Bez obu
     * granic {@code null}.
     */
    public static Predicate between(CriteriaBuilder cb, Expression<BigDecimal> amount, BigDecimal from,
            BigDecimal to) {
        if (from == null && to == null) {
            return null;
        }
        BigDecimal low = from;
        BigDecimal high = to;
        if (low != null && high != null && low.compareTo(high) > 0) {
            low = to;
            high = from;
        }
        if (low == null) {
            return cb.lessThanOrEqualTo(amount, high);
        }
        if (high == null) {
            return cb.greaterThanOrEqualTo(amount, low);
        }
        return cb.between(amount, low, high);
    }
}
