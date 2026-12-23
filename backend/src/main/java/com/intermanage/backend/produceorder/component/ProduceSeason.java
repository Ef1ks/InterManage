package com.intermanage.backend.produceorder.component;

import java.time.LocalDate;
import java.time.MonthDay;
import java.time.YearMonth;
import java.time.temporal.ChronoUnit;
import java.util.List;

import com.intermanage.backend.staff.component.ScheduleCalendar;

/**
 * Który dzień zeszłego roku odpowiada dniowi tego roku i jaki popyt podaje na dzień kalendarz sezonowości. Zwykły dzień
 * porównujemy z tym samym dniem tygodnia 52 tygodnie wcześniej. Przed świętami ludzie kupują pod święto, a nie pod dzień
 * tygodnia, więc tam liczy się odległość od Wielkanocy albo ta sama data.
 */
public final class ProduceSeason {

    public static final int MONTHS = 12;

    private static final int YEAR_AGO_DAYS = 364;
    private static final int BEFORE_EASTER = 10;
    private static final int AFTER_EASTER = 2;
    /** Wartość miesiąca z kalendarza obowiązuje w jego środku, pomiędzy przechodzi płynnie. */
    private static final int MID_MONTH = 15;

    private record Span(MonthDay from, MonthDay to) {

        boolean contains(LocalDate day) {
            MonthDay value = MonthDay.from(day);
            return !value.isBefore(from) && !value.isAfter(to);
        }
    }

    private static final Span CHRISTMAS = new Span(MonthDay.of(12, 14), MonthDay.of(12, 31));
    /** Okolice świąt ze stałą datą: majówka, 15 sierpnia, Wszystkich Świętych, 11 listopada, Boże Narodzenie i Nowy Rok. */
    private static final List<Span> FIXED = List.of(
            new Span(MonthDay.of(1, 1), MonthDay.of(1, 2)),
            new Span(MonthDay.of(4, 28), MonthDay.of(5, 4)),
            new Span(MonthDay.of(8, 12), MonthDay.of(8, 16)),
            new Span(MonthDay.of(10, 28), MonthDay.of(11, 2)),
            new Span(MonthDay.of(11, 8), MonthDay.of(11, 12)),
            CHRISTMAS);

    /** Ostatnie zakupy przed Wigilią (z Wigilią) i dni przed Wielkanocą, w których dzień tygodnia nie ma znaczenia. */
    private static final Span CHRISTMAS_EVE = new Span(MonthDay.of(12, 21), MonthDay.of(12, 24));
    private static final int EASTER_EVE = 3;

    private ProduceSeason() {
    }

    /** Czy dzień leży przy święcie, które zmienia zakupy warzyw. */
    public static boolean isHolidaySeason(LocalDate day) {
        return nearEaster(day) || nearFixedHoliday(day);
    }

    /** Czy dzień leży przy Bożym Narodzeniu albo Wielkanocy: zakupy zmieniają się wtedy co roku mocno i tak samo. */
    public static boolean isFeastSeason(LocalDate day) {
        return nearEaster(day) || CHRISTMAS.contains(day);
    }

    /** Czy to ostatnie zakupy przed świętami: o sprzedaży decyduje wtedy odległość od świąt, nie dzień tygodnia. */
    public static boolean isFeastEve(LocalDate day) {
        long toEaster = ChronoUnit.DAYS.between(day, ScheduleCalendar.easter(day.getYear()));
        return CHRISTMAS_EVE.contains(day) || toEaster > 0 && toEaster <= EASTER_EVE;
    }

    private static boolean nearFixedHoliday(LocalDate day) {
        return FIXED.stream().anyMatch(span -> span.contains(day));
    }

    private static boolean nearEaster(LocalDate day) {
        long offset = ChronoUnit.DAYS.between(ScheduleCalendar.easter(day.getYear()), day);
        return offset >= -BEFORE_EASTER && offset <= AFTER_EASTER;
    }

    /** Dzień zeszłego roku, z którym porównujemy {@code day}. */
    public static LocalDate yearAgo(LocalDate day) {
        if (nearEaster(day)) {
            long offset = ChronoUnit.DAYS.between(ScheduleCalendar.easter(day.getYear()), day);
            return ScheduleCalendar.easter(day.getYear() - 1).plusDays(offset);
        }
        return nearFixedHoliday(day) ? day.minusYears(1) : day.minusDays(YEAR_AGO_DAYS);
    }

    /** Popyt 0-100 na dzień z wartości miesięcy (od stycznia). */
    public static double demand(int[] months, LocalDate day) {
        LocalDate middle = day.withDayOfMonth(MID_MONTH);
        YearMonth month = YearMonth.from(day);
        LocalDate from = day.isBefore(middle) ? month.minusMonths(1).atDay(MID_MONTH) : middle;
        LocalDate to = day.isBefore(middle) ? middle : month.plusMonths(1).atDay(MID_MONTH);
        double share = (double) ChronoUnit.DAYS.between(from, day) / ChronoUnit.DAYS.between(from, to);
        return months[from.getMonthValue() - 1] * (1 - share) + months[to.getMonthValue() - 1] * share;
    }

    public static boolean isComplete(int[] months) {
        return months != null && months.length == MONTHS;
    }
}
