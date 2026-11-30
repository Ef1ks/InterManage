package com.intermanage.backend.document.component;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.service.DocumentKsefLinkService;
import com.intermanage.backend.ksef.entity.KsefConnection;
import com.intermanage.backend.ksef.repository.KsefConnectionRepository;

/**
 * W tle przypina pewne pary faktura KSeF - przyjęcie PZ i faktura korygująca - korekta od dostawcy WZ
 * ({@link DocumentKsefLinkService#linkCertain}): ten sam dostawca, kwota co do grosza, jedyna para po obu stronach.
 * Pary niepewne zostają do zatwierdzenia w „Automatycznym przypisaniu faktur”. Przypięcie ogłasza na żywo
 * ({@code documents}, {@code auto-linked}), żeby pracownik wiedział, że coś się zmieniło. Tylko na produkcji
 * ({@code app.ksef.auto-link-enabled}).
 */
@Component
public class AutoInvoiceLinkJob {

    private static final Logger log = LoggerFactory.getLogger(AutoInvoiceLinkJob.class);
    private static final List<DocumentType> TYPES = List.of(DocumentType.PZ, DocumentType.WZ);

    private final KsefConnectionRepository connections;
    private final DocumentKsefLinkService ksefLinks;
    private final LiveEvents live;
    private final boolean enabled;

    public AutoInvoiceLinkJob(KsefConnectionRepository connections, DocumentKsefLinkService ksefLinks,
            LiveEvents live, @Value("${app.ksef.auto-link-enabled}") boolean enabled) {
        this.connections = connections;
        this.ksefLinks = ksefLinks;
        this.live = live;
        this.enabled = enabled;
    }

    @Scheduled(fixedDelayString = "${app.ksef.auto-link-interval}", initialDelayString = "PT6M")
    public void schedule() {
        if (enabled) {
            run();
        }
    }

    /** Jeden przebieg po sklepach z połączeniem KSeF; zwraca liczbę przypiętych par. */
    public int run() {
        int total = 0;
        for (UUID storeId : connections.findAll().stream().map(KsefConnection::getStoreId).toList()) {
            for (DocumentType type : TYPES) {
                try {
                    int linked = ksefLinks.linkCertain(storeId, type).size();
                    if (linked > 0) {
                        log.info("Sklep {}: {} faktur KSeF przypiętych automatycznie ({})", storeId, linked, type);
                        live.publish(storeId, "documents", Map.of("action", "auto-linked", "type", type.name(),
                                "count", linked));
                    }
                    total += linked;
                } catch (RuntimeException e) {
                    log.warn("Automatyczne przypinanie faktur ({}) w sklepie {} nie powiodło się: {}", type, storeId,
                            e.getMessage());
                }
            }
        }
        return total;
    }
}
