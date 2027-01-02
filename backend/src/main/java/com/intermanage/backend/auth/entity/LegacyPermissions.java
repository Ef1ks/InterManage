package com.intermanage.backend.auth.entity;

import static com.intermanage.backend.auth.entity.PermissionCategory.*;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * Dawny zapis uprawnień (30 kategorii, {@code SALES} = wszystkie raporty) na dzisiejszy, po module. Każdy moduł przejmuje
 * poziom kategorii, która chroniła go wcześniej, więc nikt nie traci ani nie zyskuje dostępu. To samo, co migracja V349
 * (pilnuje test), potrzebne dla dawnych ról i propozycji hierarchii przesłanych przed zmianą.
 */
public final class LegacyPermissions {

    /** {@code fromEdit}: moduł był wcześniej tylko dla osób z edycją {@code source} i dostaje od nich Użytkowanie. */
    public record Origin(PermissionCategory module, PermissionCategory source, boolean fromEdit) {
    }

    public static final List<Origin> ORIGINS = origins();

    private LegacyPermissions() {
    }

    public static Map<PermissionCategory, PermissionLevel> expand(Map<PermissionCategory, PermissionLevel> legacy) {
        Map<PermissionCategory, PermissionLevel> result = new EnumMap<>(PermissionCategory.class);
        legacy.forEach((category, level) -> {
            if (category.assignable()) {
                result.put(category, level.atMost(category.highest()));
            }
        });
        for (Origin origin : ORIGINS) {
            PermissionLevel level = legacy.get(origin.source());
            if (level == null || origin.fromEdit() && level != PermissionLevel.EDIT
                    || legacy.containsKey(origin.module())) {
                continue;
            }
            result.merge(origin.module(), level.atMost(origin.module().highest()), PermissionLevel::higher);
        }
        return result;
    }

    private static List<Origin> origins() {
        List<Origin> result = new ArrayList<>();
        for (PermissionCategory category : PermissionCategory.values()) {
            if (category.report()) {
                result.add(new Origin(category, SALES, false));
            }
        }
        for (PermissionCategory category : List.of(BASE_DELIVERY, PRODUCE_PRICES, BAKERY_CHECK, CAD_PRIORITY,
                PLU_PRIORITY, SUPPLIER_RETURNS, LEAFLET, PROMO_SETUP, LEAFLET_LABELS, MEA_CODES, MEA_ONLINE,
                PROTOCOL_ENTRY, COLLECTOR_LISTS, COLLECTOR_INVENTORIES, COLLECTOR_ORDERS, COLLECTOR_PROMOTIONS)) {
            result.add(new Origin(category, DATA_ENTRY, false));
        }
        result.add(new Origin(ARTICLE_CHANGES, DATA_ENTRY, true));
        result.add(new Origin(LEAFLET_LABELS, INVENTORY, false));
        result.add(new Origin(INVENTORY_COUNT, INVENTORY, false));
        result.add(new Origin(STOCKTAKE, INVENTORY, false));
        result.add(new Origin(COLLECTOR_DEVICES, INVENTORY, true));
        result.add(new Origin(SMOKEHOUSE_RECIPES, BUTCHER_PRODUCTION, false));
        result.add(new Origin(SHELF_EXPIRY, SHELF_MAP, false));
        result.add(new Origin(SHELF_ROUNDS, SHELF_MAP, false));
        result.add(new Origin(HIERARCHY, STAFF, false));
        return List.copyOf(result);
    }
}
