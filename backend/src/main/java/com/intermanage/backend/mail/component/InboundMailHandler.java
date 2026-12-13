package com.intermanage.backend.mail.component;

import com.intermanage.backend.mail.entity.InboundMail;

/**
 * Moduł, który przyjmuje maile ze skrzynki (np. oferty hurtowni). Każdy handler dostaje mail po kolei, aż któryś go
 * przyjmie; działa w transakcji odczytu maila, więc błąd wycofuje jego zmiany, a mail zostaje z opisem błędu.
 */
public interface InboundMailHandler {

    /** Krótka nazwa zapisywana przy mailu ({@code inbound_mails.handler}), np. {@code OFFER}. */
    String key();

    /** {@code true}, gdy mail był dla tego modułu i został wczytany. */
    boolean handle(InboundMail mail, ReceivedMail received);

    /**
     * Czy moduł czeka teraz na maile. Zadanie w tle sprawdza skrzynkę tylko wtedy, gdy czeka choć jeden (np. oferty:
     * dopóki któraś hurtownia nie przysłała dzisiejszej). Ręczne odświeżenie sprawdza ją zawsze.
     */
    default boolean waiting() {
        return true;
    }
}
