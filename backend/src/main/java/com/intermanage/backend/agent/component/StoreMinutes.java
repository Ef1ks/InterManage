package com.intermanage.backend.agent.component;

import java.time.Duration;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Minuta godziny, w której sklep dostaje makra co godzinę (ceny na kasy, sprzedaż godzinowa): od 1 do {@value #MINUTES},
 * kolejny sklep kolejna minuta, żeby sklepy nie pytały serwera i programów naraz. Kolejność to data założenia sklepu, więc
 * nowy sklep nie przesuwa pozostałych; dopiero szesnasty dzieli minutę z pierwszym.
 */
@Component
public class StoreMinutes {

    public static final int MINUTES = 15;

    private final StoreRepository stores;

    public StoreMinutes(StoreRepository stores) {
        this.stores = stores;
    }

    public int of(UUID storeId) {
        List<UUID> ids = stores.findAll().stream()
                .sorted(Comparator.comparing(Store::getCreatedAt).thenComparing(Store::getId)).map(Store::getId).toList();
        return Math.max(ids.indexOf(storeId), 0) % MINUTES + 1;
    }

    /** Najbliższa taka minuta nie wcześniej niż {@code from}. */
    public static Instant next(Instant from, int minute) {
        ZonedDateTime local = from.atZone(StoreTime.ZONE);
        Instant slot = local.truncatedTo(ChronoUnit.HOURS).toInstant().plus(Duration.ofMinutes(minute));
        return slot.isBefore(from) ? slot.plus(Duration.ofHours(1)) : slot;
    }

    /** Ostatnia taka minuta nie później niż {@code now}. */
    public static Instant last(Instant now, int minute) {
        return next(now, minute).equals(now) ? now : next(now, minute).minus(Duration.ofHours(1));
    }
}
