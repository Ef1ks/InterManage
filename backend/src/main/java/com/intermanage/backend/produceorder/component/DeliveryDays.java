package com.intermanage.backend.produceorder.component;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.EnumSet;
import java.util.Set;

import com.intermanage.backend.staff.component.ScheduleCalendar;

/** Stałe dni dostaw warzyw: wtorek, czwartek i sobota bez świąt (ta sama lista we froncie, {@code delivery-days.ts}). */
public final class DeliveryDays {

    private static final Set<DayOfWeek> REGULAR = EnumSet.of(DayOfWeek.TUESDAY, DayOfWeek.THURSDAY, DayOfWeek.SATURDAY);

    private DeliveryDays() {
    }

    public static boolean isRegular(LocalDate day) {
        return REGULAR.contains(day.getDayOfWeek()) && !ScheduleCalendar.isClosed(day);
    }

    /** Pierwsza stała dostawa po podanym dniu. */
    public static LocalDate nextAfter(LocalDate day) {
        LocalDate next = day.plusDays(1);
        while (!isRegular(next)) {
            next = next.plusDays(1);
        }
        return next;
    }

    /** Rozrzut z formularza IMC to dzień wysyłki z bazy, towar jest w sklepie następnego dnia. */
    public static LocalDate ofDispatch(LocalDate dispatch) {
        return dispatch.plusDays(1);
    }
}
