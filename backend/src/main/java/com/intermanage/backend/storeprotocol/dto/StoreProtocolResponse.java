package com.intermanage.backend.storeprotocol.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.store.entity.ProtocolKind;

/**
 * Zlecony protokół. {@code status}: {@code WAITING} (makro w kolejce), {@code RUNNING}, {@code DONE}, {@code FAILED}
 * (powód w {@code failure}, „Ponów”), {@code CANCELLED}. {@code lines}: co naprawdę zlecono.
 */
public record StoreProtocolResponse(UUID id, UUID proposalId, ProtocolKind kind, String label, int copies,
        String status, String failure, List<Line> lines, Instant createdAt, String computer, Integer queuePosition) {

    public record Line(String itm8, String ean, String name, BigDecimal quantity) {
    }
}
