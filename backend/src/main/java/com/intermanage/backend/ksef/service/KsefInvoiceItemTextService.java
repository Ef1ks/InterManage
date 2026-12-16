package com.intermanage.backend.ksef.service;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.data.domain.PageRequest;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.ksef.component.InvoiceItemText;
import com.intermanage.backend.ksef.component.KsefInvoiceReader;
import com.intermanage.backend.ksef.repository.KsefInvoiceItemTextRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceXmlRepository;

/**
 * Pozycje faktur do wyszukiwania po produkcie (V276). Nowe faktury zapisuje {@link KsefCorrectedInvoiceService#readXml},
 * a te z XML sprzed V276 uzupełnia się raz po starcie, w tle i bez KSeF (więc też na becie).
 */
@Service
public class KsefInvoiceItemTextService {

    private static final Logger log = LoggerFactory.getLogger(KsefInvoiceItemTextService.class);
    private static final int BATCH = 100;

    private final KsefInvoiceItemTextRepository texts;
    private final KsefInvoiceXmlRepository xmlFiles;
    private final KsefInvoiceReader reader;
    private final TransactionTemplate transaction;

    public KsefInvoiceItemTextService(KsefInvoiceItemTextRepository texts, KsefInvoiceXmlRepository xmlFiles,
            KsefInvoiceReader reader, TransactionTemplate transaction) {
        this.texts = texts;
        this.xmlFiles = xmlFiles;
        this.reader = reader;
        this.transaction = transaction;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void fillOnStart() {
        Thread.ofVirtual().name("ksef-item-texts").start(() -> {
            try {
                int count = fillMissing();
                if (count > 0) {
                    log.info("Pozycje faktur do wyszukiwania: uzupełniono {} faktur", count);
                }
            } catch (RuntimeException e) {
                log.warn("Nie udało się uzupełnić pozycji faktur do wyszukiwania", e);
            }
        });
    }

    /** Faktury z XML w bazie bez zapisanych pozycji; zwraca ich liczbę. */
    public int fillMissing() {
        int count = 0;
        while (true) {
            List<UUID> ids = texts.findMissing(PageRequest.of(0, BATCH));
            if (ids.isEmpty()) {
                return count;
            }
            transaction.executeWithoutResult(status -> xmlFiles.findAllById(ids)
                    .forEach(xml -> store(xml.getInvoiceId(), xml.getContent())));
            count += ids.size();
        }
    }

    /** Pozycje jednej faktury, w bieżącej transakcji; nieczytelny XML zapisuje pusty tekst. */
    public void store(UUID invoiceId, byte[] xml) {
        String content;
        try {
            content = InvoiceItemText.of(reader.lineCodes(xml));
        } catch (KsefInvoiceReader.InvalidInvoiceException e) {
            content = "";
        }
        texts.store(invoiceId, content);
    }
}
