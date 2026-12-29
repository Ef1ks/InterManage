package com.intermanage.backend.agent.component;

import com.intermanage.backend.agent.entity.StoreAgent;

/**
 * Powolny komputer sklepu (np. maszyna wirtualna): {@code #SLOW} każe odtwarzaczowi wydłużyć wszystkie limity makra
 * i przerwy {@code SLEEP}. Od RetiloDo 1.52, starszy czyta tę linię jak komentarz. Makra dostaje też przy zgłoszonej
 * blokadzie ekranu: maszyna wirtualna zgłasza ją po każdym rozłączeniu osoby, która się z nią połączyła.
 */
public final class SlowComputer {

    /** Ile razy dłużej czeka makro. */
    public static final int FACTOR = 3;

    /** ARetilo, które przy {@code ignoreLock} nie oddaje makra z powodu blokady ekranu. */
    public static final String LOCK_AGENT_VERSION = "1.23";

    private SlowComputer() {
    }

    /** Blokada ekranu nie wstrzymuje makr; przy starszym ARetilo wstrzymuje, bo i tak oddałoby makro. */
    public static boolean ignoresLock(StoreAgent agent) {
        return agent.isSlow() && AgentMachineStates.versionAtLeast(agent.getLastVersion(), 1, 23);
    }

    /** Stan komputera do przydziału makr ({@code null}, gdy komputer go nie zgłosił). */
    public static AgentMachineStates.State state(StoreAgent agent, AgentMachineStates.State state) {
        return state == null || !state.locked() || !ignoresLock(agent) ? state : state.unlocked();
    }

    /** Linia idzie na koniec, żeby numery linii w opisach błędów zostały takie jak w makrze. */
    public static String waitLonger(String macro, boolean slow) {
        return slow ? macro + (macro.endsWith("\n") ? "" : "\r\n") + "#SLOW|" + FACTOR + "\r\n" : macro;
    }
}
