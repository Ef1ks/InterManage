package com.intermanage.backend.intake.service;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Automat przyjęć co kilka minut: faktury i korekty dla potwierdzonych dostaw, wprowadzanie dostaw dostawców
 * z automatem i powiadomienia SLA. Na becie wyłączony ({@code INTAKE_AUTOMATION_ENABLED=false}), jak inne zadania.
 */
@Component
public class DeliveryAutomationJob {

    private static final Logger log = LoggerFactory.getLogger(DeliveryAutomationJob.class);

    private final DeliveryInvoiceService invoices;
    private final DeliveryEntryService entries;
    private final boolean enabled;

    public DeliveryAutomationJob(DeliveryInvoiceService invoices, DeliveryEntryService entries,
            @Value("${app.intake.automation.enabled:true}") boolean enabled) {
        this.invoices = invoices;
        this.entries = entries;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${app.intake.automation.cron:0 */5 * * * *}", zone = "Europe/Warsaw")
    public void run() {
        if (!enabled) {
            return;
        }
        try {
            int matched = invoices.matchAll();
            int entered = entries.autoEnter();
            int notified = invoices.notifyOverdue();
            if (matched + entered + notified > 0) {
                log.info("Automat przyjęć: faktury {}, wprowadzone {}, powiadomienia SLA {}", matched, entered,
                        notified);
            }
        } catch (RuntimeException e) {
            log.warn("Automat przyjęć", e);
        }
    }
}
