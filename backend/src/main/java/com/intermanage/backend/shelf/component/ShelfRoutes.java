package com.intermanage.backend.shelf.component;

import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.intermanage.backend.shelf.dto.ShelfDtos;
import com.intermanage.backend.shelf.repository.ShelfProductRepository.LocationRow;

/**
 * Kolejność obchodu z mapy: alejka (jej numer w obchodzie), odcinek, regał albo paleta w alejce, półka. Produkt na
 * kilku półkach liczy się w pierwszym miejscu na trasie.
 */
public final class ShelfRoutes {

    public static final Comparator<LocationRow> ROUTE = Comparator
            .comparing((LocationRow row) -> row.getAisleId() == null ? 1 : 0)
            .thenComparing(row -> row.getAisleRoute() == null ? Integer.MAX_VALUE : row.getAisleRoute())
            .thenComparing(row -> row.getAisleName() == null ? "" : row.getAisleName())
            .thenComparing(row -> row.getSegmentPosition() == null ? Integer.MAX_VALUE : row.getSegmentPosition())
            .thenComparing(LocationRow::getElementRoute)
            .thenComparing(LocationRow::getElementName)
            .thenComparing(LocationRow::getShelfPosition);

    private ShelfRoutes() {
    }

    /** Pierwsze miejsce każdego artykułu na trasie obchodu. */
    public static Map<String, LocationRow> firstByItm8(List<LocationRow> rows) {
        Map<String, LocationRow> result = new HashMap<>();
        for (LocationRow row : rows) {
            result.merge(row.getItm8(), row, (a, b) -> ROUTE.compare(a, b) <= 0 ? a : b);
        }
        return result;
    }

    public static ShelfDtos.Location location(LocationRow row) {
        return row == null ? null : new ShelfDtos.Location(row.getShelfId(), row.getElementId(), row.getAisleId(),
                row.getSegmentId(), label(row));
    }

    /** „Alejka 3 · Regał B · półka 2”; paleta jednotowarowa bez numeru części. */
    public static String label(LocationRow row) {
        StringBuilder text = new StringBuilder();
        if (row.getAisleName() != null) {
            text.append(row.getAisleName()).append(" · ");
        }
        text.append(row.getElementName());
        switch (row.getElementKind()) {
            case "RACK" -> text.append(" · półka ").append(row.getShelfPosition());
            case "SPLIT_PALLET" -> text.append(" · część ").append(row.getShelfPosition());
            default -> {
            }
        }
        return text.toString();
    }
}
