package com.intermanage.backend.mea.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.mea.component.AthosOrderFile;
import com.intermanage.backend.mea.dto.MeaEmeaImportResponse;
import com.intermanage.backend.mea.dto.MeaEmeaOrdersRequest;
import com.intermanage.backend.mea.entity.MeaEmeaImport;
import com.intermanage.backend.mea.entity.MeaOrder;
import com.intermanage.backend.mea.mapper.MeaEmeaImportMapper;
import com.intermanage.backend.mea.repository.MeaEmeaImportRepository;
import com.intermanage.backend.mea.repository.MeaOrderRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Jednorazowe przeniesienie historii zamówień MEA z eMEA przy przejściu sklepu na aplikację. Przeglądarka czyta
 * lokalną bazę eMEA (mea.db, kilkaset MB) i wysyła porcjami same zamówienia, a serwer składa z każdego plik V… jak
 * przy zamówieniu z aplikacji ({@link AthosOrderFile}) i zapisuje je jako wysłane w chwili wysyłki z eMEA. Dzięki temu
 * dokument MEA, zakładki listy i karta artykułu (kartony artykułu na poprzednie gazetki) czytają je bez zmian.
 * Wczytanie tylko dopisuje: zamówienie tego MEA z tą samą chwilą wysyłki nie wchodzi drugi raz.
 */
@Service
public class MeaEmeaImportService {

    private final MeaEmeaImportRepository imports;
    private final MeaOrderRepository orders;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final MeaEmeaImportMapper mapper;

    public MeaEmeaImportService(MeaEmeaImportRepository imports, MeaOrderRepository orders, StoreRepository stores,
            AppUserRepository users, MeaEmeaImportMapper mapper) {
        this.imports = imports;
        this.orders = orders;
        this.stores = stores;
        this.users = users;
        this.mapper = mapper;
    }

    @Transactional
    public MeaEmeaImportResponse start(UUID storeId, String fileName, UUID userId) {
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        storeNumber(store);
        MeaEmeaImport started = imports.save(new MeaEmeaImport(store, fileName, users.getReferenceById(userId)));
        return mapper.toResponse(started);
    }

    /** Porcja zamówień do wczytania; oddaje stan całego wczytania po tej porcji. */
    @Transactional
    public MeaEmeaImportResponse add(UUID storeId, UUID importId, MeaEmeaOrdersRequest request) {
        MeaEmeaImport emeaImport = imports.findByIdAndStoreId(importId, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono wczytania historii z eMEA"));
        Store store = emeaImport.getStore();
        String storeNumber = storeNumber(store);
        List<MeaEmeaOrdersRequest.Order> batch = request.orders();
        Set<String> known = new HashSet<>();
        orders.findEmeaKeys(storeId, batch.stream().map(order -> order.number().strip()).toList())
                .forEach(key -> known.add(key.getNumber() + "|" + key.getSavedAt()));
        for (MeaEmeaOrdersRequest.Order order : batch) {
            String number = order.number().strip();
            // eMEA zapisuje czas z dokładnością .NET (7 cyfr po przecinku), baza trzyma mikrosekundy i zaokrągla:
            // ucięte tutaj są te same przy zapisie i przy porównaniu z poprzednim wczytaniem.
            Instant sentAt = order.sentAt().atZone(StoreTime.ZONE).toInstant().truncatedTo(ChronoUnit.MICROS);
            if (!known.add(number + "|" + sentAt)) {
                emeaImport.skipped();
                continue;
            }
            List<AthosOrderFile.Line> lines = order.lines().stream()
                    .map(line -> new AthosOrderFile.Line(line.itm8().strip(), colis(line.colis())))
                    .toList();
            String content;
            try {
                content = AthosOrderFile.content(number, lines);
            } catch (AthosOrderFile.InvalidOrder exception) {
                emeaImport.invalid();
                continue;
            }
            int positions = 0;
            int colis = 0;
            for (AthosOrderFile.Line line : lines) {
                int lineColis = 0;
                for (int value : line.colis()) {
                    lineColis += value;
                }
                if (lineColis > 0) {
                    positions++;
                    colis += lineColis;
                }
            }
            orders.save(MeaOrder.fromEmea(store, number, AthosOrderFile.zipName(number, storeNumber), content,
                    positions, colis, sentAt, emeaImport));
            emeaImport.added(sentAt, colis);
        }
        orders.flush();
        return mapper.toResponse(emeaImport);
    }

    @Transactional(readOnly = true)
    public List<MeaEmeaImportResponse> list(UUID storeId) {
        return imports.findByStoreIdOrderByImportedAtDesc(storeId).stream().map(mapper::toResponse).toList();
    }

    /** Kartony R1-R4; eMEA zapisuje -1 przy rozrzucie bez daty, a ATHOS dostaje wtedy zera. */
    private static int[] colis(List<Integer> values) {
        int[] result = new int[AthosOrderFile.DISPATCHES];
        for (int index = 0; index < Math.min(values.size(), result.length); index++) {
            Integer value = values.get(index);
            result[index] = value == null || value < 0 ? 0 : value;
        }
        return result;
    }

    private static String storeNumber(Store store) {
        try {
            return AthosOrderFile.storeNumber(store.getNumber());
        } catch (AthosOrderFile.InvalidOrder exception) {
            throw ApiException.badRequest(exception.getMessage());
        }
    }
}
