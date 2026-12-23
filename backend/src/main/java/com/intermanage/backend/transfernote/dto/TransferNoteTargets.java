package com.intermanage.backend.transfernote.dto;

import java.util.List;
import java.util.UUID;

/** Dla kogo może być MM: zamówienia garmażu do realizacji i sklepy z tym samym NIP-em. */
public record TransferNoteTargets(List<TransferNoteResponse.Order> orders, List<TargetStore> stores) {

    public record TargetStore(UUID id, String number, String name) {
    }
}
