package com.intermanage.backend.assistant.component;

import java.time.LocalDate;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.assistant.repository.AssistantMessageRepository;
import com.intermanage.backend.common.component.StoreTime;

/**
 * Co noc usuwa z rozmów informacje z internetu starsze niż 2 lata: dłużej nie pozwalają ich trzymać warunki Google.
 * Pytanie i reszta odpowiedzi zostają (uzgodniony wyjątek od zasady, że niczego nie usuwamy bezpowrotnie).
 */
@Component
public class AssistantWebCleanup {

    private static final Logger log = LoggerFactory.getLogger(AssistantWebCleanup.class);
    static final int YEARS = 2;

    private final AssistantMessageRepository messages;

    public AssistantWebCleanup(AssistantMessageRepository messages) {
        this.messages = messages;
    }

    @Scheduled(cron = "0 50 3 * * *", zone = "Europe/Warsaw")
    @Transactional
    public void cleanUp() {
        int cleared = messages.clearWebResultsBefore(
                LocalDate.now(StoreTime.ZONE).minusYears(YEARS).atStartOfDay(StoreTime.ZONE).toInstant());
        if (cleared > 0) {
            log.info("Asystent: usunięto informacje z internetu starsze niż {} lata z {} odpowiedzi", YEARS, cleared);
        }
    }
}
