package com.intermanage.backend.transfernote.dto;

import java.util.List;

/**
 * MM z innych sklepów: do przyjęcia, w trakcie (przyjęcie w kolejce, na komputerze albo stanęło), ostatnio przyjęte
 * (też z różnicą).
 */
public record IncomingTransferNotes(List<TransferMovement> waiting, List<TransferMovement> underway,
        List<TransferMovement> received) {
}
