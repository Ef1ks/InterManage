package com.intermanage.backend.agent.component;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.EnumSet;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.entity.AgentMacroStatus;
import com.intermanage.backend.common.component.StoreTime;

/**
 * Godziny pracy agentów (czas sklepu, wszystkie sklepy): od rana do 20:00 wszystkie makra, potem do 21:15 tylko
 * raporty sprzedaży, a po 21:15 do rana agent przyjmuje wyłącznie prośbę o zdalne połączenie (AnyDesk). Zlecenie osoby
 * czeka w kolejce do rana, a makro, które już trwa, kończy się normalnie.
 */
@Component
public class AgentHours {

    /** Raporty sprzedaży: sprzedaż za dziś z Mercalys i raporty z Marketu. */
    private static final Set<AgentMacroKind> SALES_REPORTS = EnumSet.of(AgentMacroKind.SALES_TODAY,
            AgentMacroKind.MARKET_REPORTS);
    /** Raport z makra, które ruszyło tuż przed końcem, agent zdąży jeszcze wysłać z folderu. */
    private static final Duration LAST_REPORT = Duration.ofMinutes(10);

    private final boolean enabled;
    private final LocalTime opens;
    private final LocalTime macrosUntil;
    private final LocalTime salesUntil;

    public AgentHours(@Value("${app.agent.hours.enabled:true}") boolean enabled,
            @Value("${app.agent.hours.opens:05:00}") LocalTime opens,
            @Value("${app.agent.hours.macros-until:20:00}") LocalTime macrosUntil,
            @Value("${app.agent.hours.sales-until:21:15}") LocalTime salesUntil) {
        this.enabled = enabled;
        this.opens = opens;
        this.macrosUntil = macrosUntil;
        this.salesUntil = salesUntil;
    }

    /** Czy makro tego rodzaju może teraz ruszyć. */
    public boolean allows(AgentMacroKind kind, Instant now) {
        return between(now, SALES_REPORTS.contains(kind) ? salesUntil : macrosUntil);
    }

    /** Zlecenie z kolejki, które po godzinach makr czeka do rana: raportów sprzedaży nie wstrzymuje. */
    public boolean waitsForMorning(AgentMacroKind kind, AgentMacroStatus status, Instant now) {
        return status == AgentMacroStatus.QUEUED && !allows(kind, now);
    }

    /** Dlaczego makro czeka (dla zlecającego). */
    public String reason(AgentMacroKind kind) {
        return SALES_REPORTS.contains(kind)
                ? "raporty sprzedaży idą od " + opens + " do " + salesUntil
                : "makra idą od " + opens + " do " + macrosUntil + ", to ruszy rano";
    }

    /** Czy agent zapisuje pliki, pilnuje folderów i robi resztę swojej pracy (zdalne połączenie działa zawsze). */
    public boolean open(Instant now) {
        return between(now, salesUntil);
    }

    /** Czy agent może jeszcze wysłać raport z folderu. */
    public boolean takesReports(Instant now) {
        return between(now, salesUntil.plus(LAST_REPORT));
    }

    private boolean between(Instant now, LocalTime until) {
        LocalTime time = now.atZone(StoreTime.ZONE).toLocalTime();
        return !enabled || !time.isBefore(opens) && time.isBefore(until);
    }
}
