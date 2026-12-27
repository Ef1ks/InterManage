package com.intermanage.backend.plucard.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Zlecenie kodu PLU. {@code status}: {@code LINKING} (czeka na dopięcie wolnego kodu 24: swojego albo innego
 * artykułu z tego samego „Tak”), {@code WAITING} (makro Karty PLU w kolejce), {@code RUNNING}, {@code DONE}, {@code FAILED} (powód w {@code failure}, „Ponów”), {@code CANCELLED}.
 * {@code scaleEan}: kod 24, na którym jest PLU (do cenówek), {@code newScaleCode}: kod 24 dopinany z wolnych kodów,
 * {@code pluCode}: numer PLU odczytany przez makro (po {@code DONE}). {@code textsOnly}: zmiana samej Karty PLU
 * artykułu, który ma już kod PLU (skład, producent, przechowywanie, termin), bez nowego kodu. {@code removePlu}: samo usunięcie kodu PLU
 * (po {@code DONE} artykuł nie ma kodu PLU).
 */
public record PluCodeResponse(
        UUID id,
        UUID proposalId,
        String itm8,
        String name,
        String scaleEan,
        boolean newScaleCode,
        String status,
        String pluCode,
        String failure,
        boolean withPluCard,
        boolean textsOnly,
        boolean removePlu,
        String computer,
        Integer queuePosition,
        Instant createdAt) {
}
