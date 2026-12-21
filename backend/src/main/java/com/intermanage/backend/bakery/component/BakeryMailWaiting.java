package com.intermanage.backend.bakery.component;

import java.time.Duration;
import java.time.Instant;

import org.springframework.stereotype.Component;

import com.intermanage.backend.bakery.repository.BakeryCheckRepository;
import com.intermanage.backend.mail.component.InboundMailHandler;
import com.intermanage.backend.mail.component.ReceivedMail;
import com.intermanage.backend.mail.entity.InboundMail;

/**
 * Weryfikacja piekarni czeka na odpowiedzi piekarni, dopóki któraś faktura czeka na korektę (błędy wysłane w ostatnich
 * 30 dniach): zadanie w tle sprawdza wtedy skrzynkę. Maili nie przyjmuje (zostają bez modułu, więc oferty hurtowni
 * dalej je dostają), bo korespondencja czyta je po adresie piekarni.
 */
@Component
public class BakeryMailWaiting implements InboundMailHandler {

    private static final Duration WAIT = Duration.ofDays(30);

    private final BakeryCheckRepository checks;

    public BakeryMailWaiting(BakeryCheckRepository checks) {
        this.checks = checks;
    }

    @Override
    public String key() {
        return "BAKERY";
    }

    @Override
    public boolean handle(InboundMail mail, ReceivedMail received) {
        return false;
    }

    @Override
    public boolean waiting() {
        return checks.anyAwaitingCorrection(Instant.now().minus(WAIT));
    }
}
