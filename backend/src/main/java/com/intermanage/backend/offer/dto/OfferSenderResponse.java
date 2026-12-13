package com.intermanage.backend.offer.dto;

import java.time.Instant;
import java.util.UUID;

/** Hurtownia z listy: adres albo domena, nazwa, ostatnia oferta i czy dzisiejsza już przyszła. */
public record OfferSenderResponse(UUID id, String address, String name, Instant lastOfferAt, boolean receivedToday) {
}
