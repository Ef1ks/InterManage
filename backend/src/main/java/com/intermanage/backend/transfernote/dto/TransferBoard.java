package com.intermanage.backend.transfernote.dto;

import java.util.List;

/**
 * Panel „MM między sklepami”: MM przychodzące i wydane (otwarte bez względu na wiek, zakończone z ostatnich dni) oraz
 * niedokończone wydania i poprawki, np. MM z kolektora bez wybranego sklepu.
 */
public record TransferBoard(List<TransferMovement> incoming, List<TransferMovement> outgoing,
        List<TransferNoteResponse> drafts) {

    /**
     * Liczniki w menu: do przeliczenia, do przyjęcia na komputerze, różnice do wprowadzenia, niedokończone i wystawione
     * prosto w Mercalys bez wskazanego sklepu. {@code unpaired}: przyjęcia bez wydania, u przyjmującego i u wydającego;
     * {@code unassignedReceipts}: przyjęcia z Mercalys bez wskazanego sklepu.
     */
    public record Counts(int toCount, long toEnter, long differences, int drafts, int unassigned, int unpaired,
            int unassignedReceipts) {
    }
}
