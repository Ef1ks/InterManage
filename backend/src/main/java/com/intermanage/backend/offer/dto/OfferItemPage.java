package com.intermanage.backend.offer.dto;

import java.util.List;

/**
 * Strona listy zamawiacza. {@code deals}: ile przecenionych przy tych filtrach, {@code hiddenCadencier}: ile schował
 * filtr cadencier, {@code photosPending}: zdjęcia tej strony sprawdzają się jeszcze w tle.
 */
public record OfferItemPage(List<OfferItemResponse> items, int total, int deals, int hiddenCadencier,
        boolean hasMore, boolean photosPending) {
}
