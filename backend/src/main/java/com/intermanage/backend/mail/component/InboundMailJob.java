package com.intermanage.backend.mail.component;

import java.util.concurrent.atomic.AtomicBoolean;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.mail.service.InboundMailService;

/**
 * Sprawdzanie skrzynki na oferty co {@code app.mail.inbox.interval} (domyślnie 20 min), gdy jest ustawiona
 * i włączona ({@code app.mail.inbox.enabled}; beta ma je wyłączone), a któryś moduł czeka na maile (oferty: od 6:00,
 * dopóki któraś hurtownia z listy nie przysłała dzisiejszej, potem do następnego dnia cisza). Na wirtualnym wątku, najwyżej jeden
 * przebieg.
 */
@Component
public class InboundMailJob {

    private static final Logger log = LoggerFactory.getLogger(InboundMailJob.class);

    private final InboundMailService service;
    private final boolean enabled;
    private final AtomicBoolean running = new AtomicBoolean();

    public InboundMailJob(InboundMailService service, @Value("${app.mail.inbox.enabled:true}") boolean enabled) {
        this.service = service;
        this.enabled = enabled;
    }

    @Scheduled(initialDelayString = "PT2M", fixedDelayString = "${app.mail.inbox.interval:PT20M}")
    public void schedule() {
        if (enabled && service.configured() && service.anyWaiting() && running.compareAndSet(false, true)) {
            Thread.ofVirtual().name("inbound-mail").start(() -> {
                try {
                    service.fetch(false);
                } catch (ApiException exception) {
                    log.debug("Poczta przychodząca: {}", exception.getMessage());
                } catch (RuntimeException exception) {
                    log.warn("Poczta przychodząca: przebieg nieudany", exception);
                } finally {
                    running.set(false);
                }
            });
        }
    }
}
