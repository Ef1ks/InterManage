package com.intermanage.backend.salefix.dto;

import java.util.List;
import java.util.UUID;

/**
 * Zlecenie naprawy kart z asystenta. {@code status}: {@code WAITING} (makro w kolejce), {@code RUNNING}, {@code DONE},
 * {@code PARTIAL} (makro skończyło, ale czegoś nie poprawiło), {@code FAILED} (powód w {@code failure}),
 * {@code CANCELLED}. {@code results}: co makro zrobiło przy artykułach, które już sprawdziło.
 */
public record SaleFixResponse(UUID id, String status, String failure, int itemCount, List<Result> results,
        Integer stepsDone, Integer stepsTotal, String computer, Integer queuePosition) {

    /** Bez {@code changes} i {@code problems} karta była już dobra. */
    public record Result(String itm8, List<String> changes, List<String> problems) {
    }
}
