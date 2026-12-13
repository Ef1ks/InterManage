package com.intermanage.backend.offer.component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.intermanage.backend.mail.component.InboundMailHandler;
import com.intermanage.backend.mail.component.ReceivedMail;
import com.intermanage.backend.mail.component.ReceivedMail.Attachment;
import com.intermanage.backend.mail.entity.InboundMail;
import com.intermanage.backend.offer.entity.OfferSender;
import com.intermanage.backend.offer.entity.SupplierOffer;
import com.intermanage.backend.offer.entity.SupplierOfferLine;
import com.intermanage.backend.offer.repository.OfferSenderRepository;
import com.intermanage.backend.offer.repository.SupplierOfferLineRepository;
import com.intermanage.backend.offer.repository.SupplierOfferRepository;
import com.intermanage.backend.product.service.ProductPhotoStore;

/**
 * Oferta hurtowni z maila: tylko od nadawcy z listy hurtowni ({@code offer_senders}: adres albo domena), a z maila
 * każdy załącznik {@code .txt} w formacie {@link OfferTxtParser} to osobna oferta. Po zapisaniu zdjęcia jej EAN-ów
 * sprawdzają się w tle. Moduł czeka na maile ({@link #waiting()}) od {@code app.offers.check-from} (6:00), dopóki
 * któraś hurtownia z listy nie przysłała oferty dzisiaj; oferta z nocy liczy się jako dzisiejsza.
 */
@Component
public class SupplierOfferMailHandler implements InboundMailHandler {

    private static final Logger log = LoggerFactory.getLogger(SupplierOfferMailHandler.class);
    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");

    private final SupplierOfferRepository offers;
    private final SupplierOfferLineRepository lines;
    private final OfferSenderRepository senders;
    private final ProductPhotoStore photos;
    private final LocalTime checkFrom;

    public SupplierOfferMailHandler(SupplierOfferRepository offers, SupplierOfferLineRepository lines,
            OfferSenderRepository senders, ProductPhotoStore photos,
            @Value("${app.offers.check-from:06:00}") String checkFrom) {
        this.checkFrom = LocalTime.parse(checkFrom.strip());
        this.offers = offers;
        this.lines = lines;
        this.senders = senders;
        this.photos = photos;
    }

    @Override
    public String key() {
        return "OFFER";
    }

    @Override
    public boolean waiting() {
        if (LocalTime.now(WARSAW).isBefore(checkFrom)) {
            return false;
        }
        List<OfferSender> active = senders.findByDeletedAtIsNullOrderByName();
        if (active.isEmpty()) {
            return false;
        }
        Instant today = LocalDate.now(WARSAW).atStartOfDay(WARSAW).toInstant();
        Set<UUID> done = offers.findLastOffers(active.stream().map(OfferSender::getId).toList()).stream()
                .filter(last -> !last.getOfferedAt().isBefore(today))
                .map(SupplierOfferRepository.LastOffer::getSenderId).collect(Collectors.toSet());
        return active.stream().anyMatch(sender -> !done.contains(sender.getId()));
    }

    @Override
    public boolean handle(InboundMail mail, ReceivedMail received) {
        Optional<OfferSender> sender = sender(received.fromAddress());
        if (sender.isEmpty()) {
            return false;
        }
        List<String> eans = new ArrayList<>();
        int saved = 0;
        for (Attachment attachment : received.attachments()) {
            if (!attachment.fileName().toLowerCase(Locale.ROOT).endsWith(".txt")) {
                continue;
            }
            List<OfferTxtParser.Line> parsed = OfferTxtParser.parse(attachment.content());
            if (parsed.isEmpty()) {
                continue;
            }
            Instant offeredAt = received.sentAt() != null ? received.sentAt() : mail.getFetchedAt();
            SupplierOffer offer = offers.save(new SupplierOffer(mail.getId(), sender.get().getId(),
                    attachment.fileName(), sender.get().getName(), received.fromAddress(), offeredAt, parsed.size()));
            lines.saveAll(parsed.stream().map(line -> new SupplierOfferLine(offer.getId(), line.position(),
                    line.name(), line.ean(), line.supplierCode(), line.vatRate(), line.unit(), line.netPrice(),
                    line.packSize(), line.salePriceGross(), line.deposit())).toList());
            parsed.stream().map(OfferTxtParser.Line::ean).filter(Objects::nonNull).forEach(eans::add);
            log.info("Oferta {} od {}: {} pozycji", attachment.fileName(), received.fromAddress(), parsed.size());
            saved++;
        }
        if (saved > 0 && !eans.isEmpty() && TransactionSynchronizationManager.isSynchronizationActive()) {
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCommit() {
                    photos.refreshInBackground(eans);
                }
            });
        }
        return saved > 0;
    }

    /** Hurtownia z listy: najpierw pełny adres, potem domena. */
    private Optional<OfferSender> sender(String fromAddress) {
        List<OfferSender> active = senders.findByDeletedAtIsNullOrderByName();
        return active.stream().filter(sender -> !sender.getAddress().startsWith("@") && sender.matches(fromAddress))
                .findFirst()
                .or(() -> active.stream().filter(sender -> sender.matches(fromAddress)).findFirst());
    }
}
