package com.intermanage.backend.agent.component;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.common.component.StoreTime;

class AgentHoursTests {

    private final AgentHours hours = hours(true);

    @Test
    void macrosStopAtEightAndSalesReportsAtQuarterPastNine() {
        assertThat(hours.allows(AgentMacroKind.CORRECTION, at("04:59"))).isFalse();
        assertThat(hours.allows(AgentMacroKind.CORRECTION, at("05:00"))).isTrue();
        assertThat(hours.allows(AgentMacroKind.CORRECTION, at("19:59"))).isTrue();
        assertThat(hours.allows(AgentMacroKind.CORRECTION, at("20:00"))).isFalse();
        assertThat(hours.allows(AgentMacroKind.PENDING_LABELS, at("20:30"))).isFalse();
        for (AgentMacroKind report : new AgentMacroKind[] {AgentMacroKind.SALES_TODAY, AgentMacroKind.MARKET_REPORTS}) {
            assertThat(hours.allows(report, at("21:14"))).isTrue();
            assertThat(hours.allows(report, at("21:15"))).isFalse();
        }
    }

    @Test
    void afterLastReportAgentOnlyWaitsForRemoteHelp() {
        assertThat(hours.open(at("21:14"))).isTrue();
        assertThat(hours.open(at("21:15"))).isFalse();
        // Raport z makra, które ruszyło o 21:14, jeszcze się wgra.
        assertThat(hours.takesReports(at("21:20"))).isTrue();
        assertThat(hours.takesReports(at("21:25"))).isFalse();
        assertThat(hours.open(at("00:30"))).isFalse();
        assertThat(hours.open(at("05:00"))).isTrue();
    }

    @Test
    void onlyQueuedMacroWaitsForMorning() {
        assertThat(hours.waitsForMorning(AgentMacroKind.CORRECTION, AgentMacroStatus.QUEUED, at("20:30"))).isTrue();
        assertThat(hours.waitsForMorning(AgentMacroKind.CORRECTION, AgentMacroStatus.RUNNING, at("20:30"))).isFalse();
        assertThat(hours.waitsForMorning(AgentMacroKind.CORRECTION, AgentMacroStatus.QUEUED, at("12:00"))).isFalse();
    }

    @Test
    void switchedOffHoursAllowEverything() {
        assertThat(hours(false).allows(AgentMacroKind.CORRECTION, at("23:00"))).isTrue();
        assertThat(hours(false).open(at("23:00"))).isTrue();
    }

    private static AgentHours hours(boolean enabled) {
        return new AgentHours(enabled, LocalTime.of(5, 0), LocalTime.of(20, 0), LocalTime.of(21, 15));
    }

    private static Instant at(String time) {
        return LocalDate.of(2026, 12, 30).atTime(LocalTime.parse(time)).atZone(StoreTime.ZONE).toInstant();
    }
}
