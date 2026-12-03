package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.sales.component.PeriodSlices;
import com.intermanage.backend.sales.component.PeriodSlices.Slice;
import com.intermanage.backend.sales.dto.PeriodSalesBreakdown;

class PeriodSlicesTests {

    private static final LocalDate FROM = LocalDate.of(2026, 11, 1);
    private static final LocalDate TO = LocalDate.of(2026, 11, 30);

    @Test
    void noBreakdownIsOneUntitledSlice() {
        assertThat(PeriodSlices.split(FROM, TO, PeriodSalesBreakdown.NONE, null))
                .containsExactly(new Slice(FROM, TO, null));
    }

    @Test
    void weeksStartOnMondayByDefaultAndAreClippedToTheReport() {
        List<Slice> weeks = PeriodSlices.split(FROM, TO, PeriodSalesBreakdown.WEEK, null);
        // 1.11.2026 to niedziela: pierwszy tydzień to jeden dzień, ostatni zaczyna się w poniedziałek 30.11.
        assertThat(weeks).hasSize(6);
        assertThat(weeks.getFirst()).isEqualTo(new Slice(FROM, FROM, "Tydzień 01.11 – 01.11.2026"));
        assertThat(weeks.get(1).from()).isEqualTo(LocalDate.of(2026, 11, 2));
        assertThat(weeks.get(1).to()).isEqualTo(LocalDate.of(2026, 11, 8));
        assertThat(weeks.getLast().from()).isEqualTo(TO);
    }

    @Test
    void thursdayWeeksEndOnWednesday() {
        List<Slice> weeks = PeriodSlices.split(FROM, TO, PeriodSalesBreakdown.WEEK, DayOfWeek.THURSDAY);
        assertThat(weeks.getFirst().to()).isEqualTo(LocalDate.of(2026, 11, 4));
        assertThat(weeks.get(1).from().getDayOfWeek()).isEqualTo(DayOfWeek.THURSDAY);
        assertThat(weeks.get(1).to().getDayOfWeek()).isEqualTo(DayOfWeek.WEDNESDAY);
        assertThat(PeriodSlices.describe(PeriodSalesBreakdown.WEEK, DayOfWeek.THURSDAY))
                .isEqualTo("tygodnie czwartek – środa");
    }

    @Test
    void monthsAndQuartersNameClippedEnds() {
        List<Slice> months = PeriodSlices.split(LocalDate.of(2026, 1, 15), LocalDate.of(2026, 3, 31),
                PeriodSalesBreakdown.MONTH, null);
        assertThat(months).extracting(Slice::label)
                .containsExactly("Styczeń 2026 (15.01 – 31.01.2026)", "Luty 2026", "Marzec 2026");
        List<Slice> quarters = PeriodSlices.split(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 5, 10),
                PeriodSalesBreakdown.QUARTER, null);
        assertThat(quarters).extracting(Slice::label)
                .containsExactly("I kwartał 2026", "II kwartał 2026 (01.04 – 10.05.2026)");
    }

    @Test
    void daysAreNamed() {
        assertThat(PeriodSlices.split(FROM, FROM.plusDays(1), PeriodSalesBreakdown.DAY, null))
                .extracting(Slice::label).containsExactly("Niedziela 01.11.2026", "Poniedziałek 02.11.2026");
    }
}
