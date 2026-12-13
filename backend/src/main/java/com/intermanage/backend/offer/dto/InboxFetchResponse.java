package com.intermanage.backend.offer.dto;

/** Odświeżenie poczty: ile nowych maili, ile z nich wczytano i ile starszych wczytało się przy ponownym przejrzeniu. */
public record InboxFetchResponse(int fetched, int handled, int retried) {
}
