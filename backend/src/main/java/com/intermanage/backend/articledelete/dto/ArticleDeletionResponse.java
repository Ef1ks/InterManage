package com.intermanage.backend.articledelete.dto;

import java.util.List;
import java.util.UUID;

/**
 * Zlecenie usunięcia artykułów. {@code status}: {@code WAITING} (makro w kolejce, a przy
 * {@code waitsForTransfer} jeszcze niezlecone: najpierw ma się skończyć przeniesienie stanu), {@code RUNNING}, {@code DONE},
 * {@code FAILED} (powód w {@code failure}, „Ponów” bierze tylko nieusunięte), {@code CANCELLED}.
 */
public record ArticleDeletionResponse(UUID id, String status, String failure, List<Line> lines, String computer,
        Integer queuePosition, boolean waitsForTransfer) {

    /**
     * {@code state}: {@code PENDING}, {@code DELETED}, {@code ABSENT} (nie było go już w Mercalys) albo
     * {@code NOT_DONE}. {@code linkFailure}: dlaczego dopięcie kodów nie zostało zlecone; {@code codes}: stan zleconych.
     */
    public record Line(UUID id, UUID proposalId, String state, String linkFailure, List<Code> codes) {
    }

    /** {@code status} jak w kodach do dopięcia: {@code WAITING}, {@code DONE}, {@code FAILED}, {@code NO_ARTICLE}. */
    public record Code(String ean, String status, String failure) {
    }
}
