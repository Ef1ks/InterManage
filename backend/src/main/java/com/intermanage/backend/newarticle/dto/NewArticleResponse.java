package com.intermanage.backend.newarticle.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Zakładana kartoteka. {@code depositCode}: kaucja do ustawienia, {@code weighed}: z kodem PLU,
 * {@code byPiece}: na sztuki. {@code error}: na czym
 * stanął etap z {@code status} FAILED; {@code cardReady}: kartoteka gotowa, zostały tylko ceny na kasy.
 */
public record NewArticleResponse(UUID id, UUID proposalId, String ean, String name, String brand, String supplier,
        Short depositCode, boolean weighed, boolean byPiece, Status status, boolean articleLoaded, boolean cardReady, String error, String createdBy,
        Instant createdAt, Instant doneAt) {

    public enum Status {
        /** Plik czeka na zapis na komputerze sklepu albo na makro, które go wczyta. */
        LOADING,
        /** Plik jest w folderze sklepu, ale makro go nie wczyta: trzeba to zrobić w Mercalys. */
        LOAD_BY_HAND,
        /** Artykuł jest w Mercalys, makro ustawia kaucję albo kod PLU. */
        CARD,
        /** Kartoteka gotowa, makro drukuje oczekujące etykiety i wysyła ceny na kasy. */
        PRICES,
        FAILED,
        DONE
    }
}
