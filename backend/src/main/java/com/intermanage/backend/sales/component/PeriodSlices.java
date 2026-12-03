package com.intermanage.backend.sales.component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.TextStyle;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.intermanage.backend.sales.dto.PeriodSalesBreakdown;

/**
 * Podział okresu raportu na dni, tygodnie (od wybranego dnia tygodnia), miesiące albo kwartały kalendarzowe. Pierwszy
 * i ostatni okres są przycięte do raportu, a ich nazwa podaje wtedy prawdziwe daty.
 */
public final class PeriodSlices {

    private static final Locale POLISH = Locale.of("pl", "PL");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy", POLISH);
    private static final DateTimeFormatter DAY_SHORT = DateTimeFormatter.ofPattern("dd.MM", POLISH);
    private static final String[] QUARTERS = {"I", "II", "III", "IV"};

    /** {@code label}: nazwa okresu na wydruku i w Excelu. */
    public record Slice(LocalDate from, LocalDate to, String label) {
    }

    private PeriodSlices() {
    }

    public static List<Slice> split(LocalDate from, LocalDate to, PeriodSalesBreakdown breakdown,
            DayOfWeek weekStart) {
        List<Slice> slices = new ArrayList<>();
        if (breakdown == null || breakdown == PeriodSalesBreakdown.NONE) {
            slices.add(new Slice(from, to, null));
            return slices;
        }
        DayOfWeek firstDay = weekStart == null ? DayOfWeek.MONDAY : weekStart;
        LocalDate start = from;
        while (!start.isAfter(to)) {
            LocalDate fullStart = switch (breakdown) {
                case DAY -> start;
                case WEEK -> start.with(TemporalAdjusters.previousOrSame(firstDay));
                case MONTH -> start.withDayOfMonth(1);
                case QUARTER -> start.withMonth((start.getMonthValue() - 1) / 3 * 3 + 1).withDayOfMonth(1);
                case NONE -> throw new IllegalStateException();
            };
            LocalDate fullEnd = switch (breakdown) {
                case DAY -> start;
                case WEEK -> fullStart.plusDays(6);
                case MONTH -> fullStart.plusMonths(1).minusDays(1);
                case QUARTER -> fullStart.plusMonths(3).minusDays(1);
                case NONE -> throw new IllegalStateException();
            };
            LocalDate end = fullEnd.isAfter(to) ? to : fullEnd;
            boolean clipped = !start.equals(fullStart) || !end.equals(fullEnd);
            slices.add(new Slice(start, end, label(breakdown, start, end, fullStart, clipped)));
            start = end.plusDays(1);
        }
        return slices;
    }

    /** Opis podziału do nagłówka wydruku, np. „tygodnie czwartek – środa”. */
    public static String describe(PeriodSalesBreakdown breakdown, DayOfWeek weekStart) {
        DayOfWeek firstDay = weekStart == null ? DayOfWeek.MONDAY : weekStart;
        return switch (breakdown == null ? PeriodSalesBreakdown.NONE : breakdown) {
            case NONE -> null;
            case DAY -> "dni";
            case WEEK -> "tygodnie " + dayName(firstDay) + " – " + dayName(firstDay.minus(1));
            case MONTH -> "miesiące";
            case QUARTER -> "kwartały";
        };
    }

    private static String label(PeriodSalesBreakdown breakdown, LocalDate from, LocalDate to, LocalDate fullStart,
            boolean clipped) {
        String range = DAY_SHORT.format(from) + " – " + DAY.format(to);
        return switch (breakdown) {
            case DAY -> capitalize(from.getDayOfWeek().getDisplayName(TextStyle.FULL, POLISH)) + " " + DAY.format(from);
            case WEEK -> "Tydzień " + range;
            case MONTH -> capitalize(fullStart.getMonth().getDisplayName(TextStyle.FULL_STANDALONE, POLISH)) + " "
                    + fullStart.getYear() + (clipped ? " (" + range + ")" : "");
            case QUARTER -> QUARTERS[(fullStart.getMonthValue() - 1) / 3] + " kwartał " + fullStart.getYear()
                    + (clipped ? " (" + range + ")" : "");
            case NONE -> null;
        };
    }

    private static String dayName(DayOfWeek day) {
        return day.getDisplayName(TextStyle.FULL, POLISH);
    }

    private static String capitalize(String text) {
        return text.isEmpty() ? text : Character.toUpperCase(text.charAt(0)) + text.substring(1);
    }
}
