package com.intermanage.backend.offer.service;

import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.mail.service.InboundMailService;
import com.intermanage.backend.offer.dto.InboxFetchResponse;
import com.intermanage.backend.offer.dto.OfferSenderResponse;
import com.intermanage.backend.offer.dto.SupplierOfferListResponse;
import com.intermanage.backend.offer.dto.SupplierOfferSummary;
import com.intermanage.backend.offer.mapper.SupplierOfferMapper;
import com.intermanage.backend.offer.repository.SupplierOfferRepository;

/** Hurtownie zamawiacza z ich ostatnimi ofertami i odświeżanie poczty. Towary daje {@link OfferBoardService}. */
@Service
public class SupplierOfferService {

    private final SupplierOfferRepository offers;
    private final InboundMailService inbox;
    private final SupplierOfferMapper mapper;
    private final OfferSenderService senders;
    private final OfferSettingsService settings;

    public SupplierOfferService(SupplierOfferRepository offers, InboundMailService inbox, SupplierOfferMapper mapper,
            OfferSenderService senders, OfferSettingsService settings) {
        this.offers = offers;
        this.inbox = inbox;
        this.mapper = mapper;
        this.senders = senders;
        this.settings = settings;
    }

    @Transactional(readOnly = true)
    public SupplierOfferListResponse list(UUID storeId) {
        List<OfferSenderResponse> active = senders.list();
        List<SupplierOfferSummary> latest = active.isEmpty() ? List.of()
                : offers.findLatestApplied(active.stream().map(OfferSenderResponse::id).toList()).stream()
                        .map(mapper::toSummary).toList();
        return new SupplierOfferListResponse(inbox.configured(), latest, active, senders.unknown(),
                settings.get(storeId));
    }

    /**
     * Wymuszone odświeżenie poczty (przycisk „Odśwież pocztę”): łączy się ze skrzynką także wtedy, gdy dzisiejsze
     * oferty już są, i przegląda jeszcze raz maile, których żaden moduł nie przyjął.
     */
    public InboxFetchResponse fetch() {
        InboundMailService.FetchSummary summary = inbox.fetch(true);
        return new InboxFetchResponse(summary.fetched(), summary.handled(), summary.retried());
    }
}
