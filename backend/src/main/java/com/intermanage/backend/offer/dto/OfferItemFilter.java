package com.intermanage.backend.offer.dto;

import java.util.List;
import java.util.UUID;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Size;

/** Filtry i kolejność listy zamawiacza (parametry zapytania). Puste pola = bez filtra. */
public record OfferItemFilter(@Size(max = 200) String query, List<String> nomenclatures, List<UUID> senders,
        Cadencier cadencier, Known known, Deals deals, Sort sort, Boolean descending,
        @Min(0) @Max(10_000) Integer page) {

    /** Artykuły aktywne w cadencier: ukryte (bez wyraźnie tańszych od bazy), razem z resztą albo tylko one. */
    public enum Cadencier {
        HIDE, ALL, ONLY
    }

    /** Towary z kartoteki sklepu albo takie, których sklep jeszcze nie ma. */
    public enum Known {
        ALL, KNOWN, NEW
    }

    /** Towary na przecenie: razem z resztą, tylko one albo lista bez nich. */
    public enum Deals {
        ALL, ONLY, WITHOUT
    }

    public enum Sort {
        ROTATION, NAME, NET_PRICE, LAST_PRICE, DIFFERENCE, STOCK, SALE_PRICE, MARGIN
    }

    public OfferItemFilter {
        nomenclatures = nomenclatures == null ? List.of() : nomenclatures;
        senders = senders == null ? List.of() : senders;
        cadencier = cadencier == null ? Cadencier.HIDE : cadencier;
        known = known == null ? Known.ALL : known;
        sort = sort == null ? Sort.ROTATION : sort;
        deals = deals == null ? Deals.ALL : deals;
        descending = descending != null && descending;
        page = page == null ? 0 : page;
    }
}
