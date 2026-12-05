package com.intermanage.backend.admin.entity;

/** Przycina tekst do długości kolumny (logi panelu zapisują to, co przyszło w żądaniu). */
public final class LogText {

    private LogText() {
    }

    public static String cut(String text, int length) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        return text.length() <= length ? text : text.substring(0, length - 1) + "…";
    }
}
