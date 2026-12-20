package com.intermanage.backend.offer.component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import com.intermanage.backend.mail.component.InboundMailHandler;
import com.intermanage.backend.mail.component.ReceivedMail;
import com.intermanage.backend.mail.component.ReceivedMail.Attachment;
import com.intermanage.backend.mail.entity.InboundMail;
import com.intermanage.backend.offer.dto.OfferItem;
import com.intermanage.backend.offer.entity.OfferSender;
import com.intermanage.backend.offer.entity.SupplierOffer;
import com.intermanage.backend.offer.repository.OfferSenderRepository;
import com.intermanage.backend.offer.repository.SupplierOfferRepository;
import com.intermanage.backend.offer.service.OfferCatalogService;

/**
 * Oferta hurtowni z maila: tylko od nadawcy z listy hurtowni ({@code offer_senders}: adres albo domena), a z maila
 * każdy załącznik {@code .txt} w formacie {@link OfferTxtParser} odświeża katalog hurtowni
 * ({@link OfferCatalogService}). Moduł czeka na maile ({@link #waiting()}) od {@code app.offers.check-from} (6:00), dopóki
 * któraś hurtownia z listy nie przysłała oferty dzisiaj; oferta z nocy liczy się jako dzisiejsza.
 */
@Component
public class SupplierOfferMailHandler implements InboundMailHandler {

    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");

    private final SupplierOfferRepository offers;
    private final OfferCatalogService catalog;
    private final OfferSenderRepository senders;
    private final LocalTime checkFrom;

    public SupplierOfferMailHandler(SupplierOfferRepository offers, OfferCatalogService catalog,
            OfferSenderRepository senders,
            @Value("${app.offers.check-from:06:00}") String checkFrom) {
        this.checkFrom = LocalTime.parse(checkFrom.strip());
        this.offers = offers;
        this.catalog = catalog;
        this.senders = senders;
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
        SupplierOffer first = null;
        List<OfferItem> items = new ArrayList<>();
        Instant offeredAt = received.sentAt() != null ? received.sentAt() : mail.getFetchedAt();
        for (Attachment attachment : received.attachments()) {
            if (!attachment.fileName().toLowerCase(Locale.ROOT).endsWith(".txt")) {
                continue;
            }
            List<OfferTxtParser.Line> parsed = OfferTxtParser.parse(attachment.content());
            if (parsed.isEmpty()) {
                continue;
            }
            SupplierOffer offer = offers.save(new SupplierOffer(mail.getId(), sender.get().getId(),
                    attachment.fileName(), sender.get().getName(), received.fromAddress(), offeredAt, parsed.size()));
            first = first == null ? offer : first;
            parsed.stream().map(OfferItem::of).forEach(items::add);
        }
        if (first == null) {
            return false;
        }
        // Kilka plików w mailu to jedna oferta: katalog odświeża się raz, całością.
        catalog.apply(first, items);
        return true;
    }

    /** Hurtownia z listy: najpierw pełny adres, potem domena. */
    private Optional<OfferSender> sender(String fromAddress) {
        List<OfferSender> active = senders.findByDeletedAtIsNullOrderByName();
        return active.stream().filter(sender -> !sender.getAddress().startsWith("@") && sender.matches(fromAddress))
                .findFirst()
                .or(() -> active.stream().filter(sender -> sender.matches(fromAddress)).findFirst());
    }
}
