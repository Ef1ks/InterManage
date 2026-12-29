package com.intermanage.backend.agent.component;

/**
 * Powolny komputer sklepu (np. maszyna wirtualna): {@code #SLOW} każe odtwarzaczowi wydłużyć wszystkie limity makra
 * i przerwy {@code SLEEP}. Od RetiloDo 1.52, starszy czyta tę linię jak komentarz.
 */
public final class SlowComputer {

    /** Ile razy dłużej czeka makro. */
    public static final int FACTOR = 3;

    private SlowComputer() {
    }

    /** Linia idzie na koniec, żeby numery linii w opisach błędów zostały takie jak w makrze. */
    public static String waitLonger(String macro, boolean slow) {
        return slow ? macro + (macro.endsWith("\n") ? "" : "\r\n") + "#SLOW|" + FACTOR + "\r\n" : macro;
    }
}
