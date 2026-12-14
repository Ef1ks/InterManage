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

    private final DeliveryFromInvoiceService fromInvoices;
    private final DeliveryInvoiceService invoices;
    private final DeliveryInvoiceAiService invoicesByAi;
    private final DeliveryEntryService entries;
    private final boolean enabled;

    public DeliveryAutomationJob(DeliveryFromInvoiceService fromInvoices, DeliveryInvoiceService invoices,
            DeliveryInvoiceAiService invoicesByAi, DeliveryEntryService entries,
            @Value("${app.intake.automation.enabled:true}") boolean enabled) {
        this.fromInvoices = fromInvoices;
        this.invoices = invoices;
        this.invoicesByAi = invoicesByAi;
        this.entries = entries;
        this.enabled = enabled;
    }

    @Scheduled(cron = "${app.intake.automation.cron:0 */5 * * * *}", zone = "Europe/Warsaw")
    public void run() {
        if (!enabled) {
            return;
        }
        try {
            int created = fromInvoices.createAll();
            int matched = invoices.matchAll() + invoicesByAi.pickAll();
            int finished = entries.syncEntered();
            int entered = entries.autoEnter();
            int notified = invoices.notifyOverdue();
            if (created + matched + finished + entered + notified > 0) {
                log.info("Automat przyjęć: dostawy z faktur {}, faktury {}, już wprowadzone {}, wprowadzone {}, "
                        + "powiadomienia SLA {}", created, matched, finished, entered, notified);
            }
        } catch (RuntimeException e) {
            log.warn("Automat przyjęć", e);
        }
    }

    /** O pełnej godzinie: dostawy z kolejki zamknięć każdego sklepu idą razem jednym makrem zamknięcia. */
    @Scheduled(cron = "${app.intake.close.cron:0 0 * * * *}", zone = "Europe/Warsaw")
    public void closeQueued() {
        if (!enabled) {
            return;
        }
        try {
            // Faktura zamknięta w międzyczasie ręcznie nie idzie do makra drugi raz.
            entries.syncEntered();
            int closing = entries.closeQueued();
            if (closing > 0) {
                log.info("Kolejka zamknięć dostaw: zlecono {}", closing);
            }
        } catch (RuntimeException e) {
            log.warn("Kolejka zamknięć dostaw", e);
        }
    }
}
