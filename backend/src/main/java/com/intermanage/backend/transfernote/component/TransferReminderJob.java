package com.intermanage.backend.transfernote.component;

import java.time.Instant;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.intermanage.backend.transfernote.service.TransferReminderService;

/**
 * Przypomnienia o czekających MM, co godzinę w dzień. Tylko na produkcji ({@code app.transfer-notes.reminders-enabled},
 * w deploy/docker-compose.yml), żeby lokalny backend nie wysyłał powiadomień pracownikom.
 */
@Component
public class TransferReminderJob {

    private final TransferReminderService reminders;
    private final boolean enabled;

    public TransferReminderJob(TransferReminderService reminders,
            @Value("${app.transfer-notes.reminders-enabled}") boolean enabled) {
        this.reminders = reminders;
        this.enabled = enabled;
    }

    @Scheduled(cron = "0 20 7-19 * * *", zone = "Europe/Warsaw")
    public void run() {
        if (enabled) {
            reminders.remind(Instant.now());
        }
    }
}
