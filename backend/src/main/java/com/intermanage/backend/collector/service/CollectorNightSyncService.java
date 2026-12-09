package com.intermanage.backend.collector.service;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.collector.dto.CollectorNightSyncResponse;
import com.intermanage.backend.collector.entity.CollectorNightSync;
import com.intermanage.backend.collector.mapper.CollectorNightSyncMapper;
import com.intermanage.backend.collector.repository.CollectorNightSyncRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Kolektory od 22:00 do 5:00 same nie łączą się z serwerem (pilnuje tego program kolektora). Na nocną pracę sklep
 * włącza łączenie na 1-{@value #MAX_NIGHTS} nocy, najpóźniej dzień wcześniej: w nocy kolektor nie zapyta serwera, więc o
 * zmianie dowiaduje się na podstawce przed 22:00. Kolektor dostaje noce w {@code /status} jako {@code night}.
 */
@Service
public class CollectorNightSyncService {

    public static final int MAX_NIGHTS = 14;

    private static final DateTimeFormatter DAY = DateTimeFormatter.BASIC_ISO_DATE;
    private static final CollectorNightSyncResponse NONE = new CollectorNightSyncResponse(null, null);

    private final CollectorNightSyncRepository nights;
    private final StoreRepository stores;
    private final CollectorNightSyncMapper mapper;

    public CollectorNightSyncService(CollectorNightSyncRepository nights, StoreRepository stores,
            CollectorNightSyncMapper mapper) {
        this.nights = nights;
        this.stores = stores;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public CollectorNightSyncResponse get(UUID storeId) {
        return current(storeId).map(mapper::toResponse).orElse(NONE);
    }

    /** Łączenie w nocy od nocy {@code firstNight} (najwcześniej jutro) przez {@code count} nocy. */
    @Transactional
    public CollectorNightSyncResponse enable(UUID storeId, LocalDate firstNight, Integer count, UUID actorId) {
        if (!stores.existsById(storeId)) {
            throw ApiException.notFound("Nie znaleziono sklepu");
        }
        if (firstNight == null || count == null) {
            throw ApiException.badRequest("Podaj pierwszą noc i liczbę nocy");
        }
        if (count < 1 || count > MAX_NIGHTS) {
            throw ApiException.badRequest("Liczba nocy: od 1 do " + MAX_NIGHTS);
        }
        if (!firstNight.isAfter(today())) {
            throw ApiException.badRequest(
                    "Łączenie w nocy włącza się najpóźniej dzień wcześniej, więc pierwsza noc to najwcześniej jutro");
        }
        CollectorNightSync night = nights.findById(storeId).orElseGet(() -> new CollectorNightSync(storeId));
        night.set(firstNight, firstNight.plusDays(count - 1L), actorId);
        return mapper.toResponse(nights.save(night));
    }

    /** Wyłączenie wraca do zwykłej przerwy nocnej; to ustawienie, nie dane, więc wiersz po prostu znika. */
    @Transactional
    public CollectorNightSyncResponse disable(UUID storeId) {
        nights.deleteById(storeId);
        return NONE;
    }

    /** Dla kolektora: {@code RRRRMMDD-RRRRMMDD} (pierwsza i ostatnia noc) albo pusty tekst. */
    @Transactional(readOnly = true)
    public String forCollector(UUID storeId) {
        return current(storeId)
                .map(night -> DAY.format(night.getFirstNight()) + "-" + DAY.format(night.getLastNight()))
                .orElse("");
    }

    /** Ustawienie, którego ostatnia noc jeszcze trwa albo przed nami (noc z wczoraj kończy się dziś o 5:00). */
    private Optional<CollectorNightSync> current(UUID storeId) {
        LocalDate yesterday = today().minusDays(1);
        return nights.findById(storeId).filter(night -> !night.getLastNight().isBefore(yesterday));
    }

    private static LocalDate today() {
        return LocalDate.now(StoreTime.ZONE);
    }
}
