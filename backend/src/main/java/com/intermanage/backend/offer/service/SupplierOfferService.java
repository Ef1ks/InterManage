package com.intermanage.backend.offer.service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.repository.DataEntryCatalogRepository;
import com.intermanage.backend.mail.service.InboundMailService;
import com.intermanage.backend.offer.dto.InboxFetchResponse;
import com.intermanage.backend.offer.dto.OfferCatalogArticle;
import com.intermanage.backend.offer.dto.SupplierOfferLineResponse;
import com.intermanage.backend.offer.dto.SupplierOfferListResponse;
import com.intermanage.backend.offer.dto.SupplierOfferResponse;
import com.intermanage.backend.offer.entity.SupplierOffer;
import com.intermanage.backend.offer.entity.SupplierOfferLine;
import com.intermanage.backend.offer.mapper.SupplierOfferMapper;
import com.intermanage.backend.offer.repository.SupplierOfferLineRepository;
import com.intermanage.backend.offer.repository.SupplierOfferRepository;
import com.intermanage.backend.product.service.ProductPhotoStore;
import com.intermanage.backend.product.service.ProductPhotoStore.StoredPhoto;

/**
 * Oferty hurtowni z maili: lista ostatnich i oferta z pozycjami połączonymi z kartoteką sklepu po EAN-ie (bieżący EAN,
 * multikody, dawne pary, jak przy wprowadzaniu danych) i ze zdjęciami zapisanymi w {@code product_photos}.
 */
@Service
public class SupplierOfferService {

    private static final ZoneId WARSAW = ZoneId.of("Europe/Warsaw");
    private static final int LIST_LIMIT = 60;

    private final SupplierOfferRepository offers;
    private final SupplierOfferLineRepository lines;
    private final DataEntryCatalogRepository catalog;
    private final ProductPhotoStore photos;
    private final InboundMailService inbox;
    private final SupplierOfferMapper mapper;
    private final OfferSenderService senders;

    public SupplierOfferService(SupplierOfferRepository offers, SupplierOfferLineRepository lines,
            DataEntryCatalogRepository catalog, ProductPhotoStore photos, InboundMailService inbox,
            SupplierOfferMapper mapper, OfferSenderService senders) {
        this.offers = offers;
        this.lines = lines;
        this.catalog = catalog;
        this.photos = photos;
        this.inbox = inbox;
        this.mapper = mapper;
        this.senders = senders;
    }

    @Transactional(readOnly = true)
    public SupplierOfferListResponse list() {
        return new SupplierOfferListResponse(inbox.configured(),
                offers.findByReplacedAtIsNullOrderByOfferedAtDesc(Limit.of(LIST_LIMIT)).stream()
                        .map(mapper::toSummary).toList(),
                senders.list(), senders.unknown());
    }

    @Transactional(readOnly = true)
    public SupplierOfferResponse offer(UUID storeId, UUID offerId) {
        SupplierOffer offer = offers.findById(offerId).filter(found -> found.getReplacedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej oferty."));
        List<SupplierOfferLine> rows = lines.findByOfferIdOrderByPosition(offerId);
        List<String> eans = rows.stream().map(SupplierOfferLine::getEan).filter(Objects::nonNull).distinct().toList();

        Map<String, OfferCatalogArticle> articles = new HashMap<>();
        List<String> keys = eans.stream().map(SupplierOfferService::key).filter(key -> !key.isEmpty()).distinct()
                .toList();
        if (!keys.isEmpty()) {
            catalog.disableJit();
            catalog.findByEans(storeId, keys.toArray(String[]::new), false, LocalDate.now(WARSAW))
                    .forEach(product -> articles.put(product.getKey(), mapper.toArticle(product)));
        }
        Map<String, StoredPhoto> stored = photos.stored(eans);
        boolean pending = stored.values().stream().anyMatch(photo -> !photo.checked());
        if (pending) {
            photos.refreshInBackground(eans);
        }
        List<SupplierOfferLineResponse> result = rows.stream().map(line -> {
            String ean = line.getEan();
            OfferCatalogArticle article = ean == null ? null : articles.get(key(ean));
            StoredPhoto photo = ean == null ? null : stored.get(ean);
            return mapper.toLine(line, article, photo == null ? new StoredPhoto(true, null, null) : photo);
        }).toList();
        return new SupplierOfferResponse(mapper.toSummary(offer), result, pending);
    }

    /**
     * Wymuszone odświeżenie poczty (przycisk „Odśwież pocztę”): łączy się ze skrzynką także wtedy, gdy dzisiejsze
     * oferty już są, i przegląda jeszcze raz maile, których żaden moduł nie przyjął.
     */
    public InboxFetchResponse fetch() {
        InboundMailService.FetchSummary summary = inbox.fetch(true);
        return new InboxFetchResponse(summary.fetched(), summary.handled(), summary.retried());
    }

    /** EAN bez zer wiodących, jak klucz w {@link DataEntryCatalogRepository#findByEans}. */
    private static String key(String ean) {
        return ean.replaceFirst("^0+", "");
    }
}
