package com.intermanage.backend.shelf.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.collector.entity.StoreCollector;
import com.intermanage.backend.collector.repository.StoreCollectorRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.shelf.component.ShelfRoutes;
import com.intermanage.backend.shelf.dto.ShelfDtos;
import com.intermanage.backend.shelf.entity.AisleSegment;
import com.intermanage.backend.shelf.entity.MapElement;
import com.intermanage.backend.shelf.entity.MapElementKind;
import com.intermanage.backend.shelf.entity.ShelfRound;
import com.intermanage.backend.shelf.mapper.ShelfMapper;
import com.intermanage.backend.shelf.repository.ShelfProductRepository;
import com.intermanage.backend.shelf.repository.ShelfProductRepository.LocationRow;
import com.intermanage.backend.shelf.repository.ShelfRoundRepository;

/**
 * Poranny obchód: pracownik w przeglądarce wybiera alejki i odcinki w kolejności i wysyła je na kolektor. Kolektor
 * pobiera listę na podstawce (partie w oknie alertu, ułożone po trasie), a obchodzi bez sieci.
 */
@Service
public class ShelfRoundService {

    static final int LIST_LIMIT = 30;

    private final ShelfRoundRepository rounds;
    private final StoreCollectorRepository collectors;
    private final AppUserRepository users;
    private final ShelfProductRepository shelfProducts;
    private final ShelfMapService map;
    private final ExpiryService expiry;
    private final ShelfMapper mapper;

    public ShelfRoundService(ShelfRoundRepository rounds, StoreCollectorRepository collectors,
            AppUserRepository users, ShelfProductRepository shelfProducts, ShelfMapService map, ExpiryService expiry,
            ShelfMapper mapper) {
        this.rounds = rounds;
        this.collectors = collectors;
        this.users = users;
        this.shelfProducts = shelfProducts;
        this.map = map;
        this.expiry = expiry;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<ShelfDtos.CollectorOption> collectors(UUID storeId) {
        return collectors.findByStore(storeId).stream().filter(c -> c.getDeletedAt() == null)
                .filter(c -> c.getPairedAt() != null)
                .map(c -> new ShelfDtos.CollectorOption(c.getId(), c.getName())).toList();
    }

    @Transactional(readOnly = true)
    public List<ShelfDtos.RoundResponse> list(UUID storeId) {
        return responses(storeId, rounds.findLatest(storeId, Limit.of(LIST_LIMIT)));
    }

    @Transactional
    public ShelfDtos.RoundResponse create(UUID storeId, ShelfDtos.RoundRequest request, UUID userId) {
        StoreCollector collector = collectors.findById(request.collectorId())
                .filter(c -> c.getStore().getId().equals(storeId) && c.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono kolektora"));
        Map<UUID, MapElement> elements = map.activeElements(storeId);
        Map<UUID, AisleSegment> segments = map.activeSegments(storeId);
        List<ShelfRound.Part> parts = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        for (ShelfDtos.RoundPartRequest part : request.parts()) {
            MapElement aisle = elements.get(part.aisleId());
            if (aisle == null || aisle.getKind() != MapElementKind.AISLE) {
                throw ApiException.badRequest("Nie ma takiej alejki na mapie");
            }
            AisleSegment segment = part.segmentId() == null ? null : segments.get(part.segmentId());
            if (part.segmentId() != null && (segment == null || !segment.getAisleId().equals(aisle.getId()))) {
                throw ApiException.badRequest("Nie ma takiego odcinka w alejce „" + aisle.getName() + "”");
            }
            parts.add(new ShelfRound.Part(aisle.getId(), part.segmentId()));
            labels.add(segment == null ? aisle.getName() : segment.getName());
        }
        String name = cut(String.join(", ", labels), 120);
        ShelfRound round = rounds.saveAndFlush(new ShelfRound(storeId, collector.getId(), name, parts, userId));
        return responses(storeId, List.of(round)).getFirst();
    }

    @Transactional
    public ShelfDtos.RoundResponse cancel(UUID storeId, UUID id, UUID userId) {
        ShelfRound round = round(storeId, id);
        round.cancel(userId);
        rounds.flush();
        return responses(storeId, List.of(round)).getFirst();
    }

    @Transactional
    public ShelfDtos.RoundResponse restore(UUID storeId, UUID id) {
        ShelfRound round = round(storeId, id);
        round.restore();
        rounds.flush();
        return responses(storeId, List.of(round)).getFirst();
    }

    /** Podgląd listy obchodu w przeglądarce (to samo, co dostanie kolektor). */
    @Transactional(readOnly = true)
    public List<ShelfDtos.RoundLine> lines(UUID storeId, UUID id) {
        return lines(storeId, round(storeId, id));
    }

    List<ShelfDtos.RoundLine> lines(UUID storeId, ShelfRound round) {
        List<ShelfRound.Part> parts = round.getParts();
        Map<String, LocationRow> first = new HashMap<>();
        Map<String, Integer> partOf = new HashMap<>();
        List<LocationRow> rows = new ArrayList<>(shelfProducts.findLocations(storeId));
        rows.sort(ShelfRoutes.ROUTE);
        for (LocationRow row : rows) {
            for (int index = 0; index < parts.size(); index++) {
                ShelfRound.Part part = parts.get(index);
                boolean inPart = part.getAisleId().equals(row.getAisleId())
                        && (part.getSegmentId() == null || part.getSegmentId().equals(row.getSegmentId()));
                Integer known = partOf.get(row.getItm8());
                if (inPart && (known == null || index < known)) {
                    partOf.put(row.getItm8(), index);
                    first.put(row.getItm8(), row);
                }
            }
        }
        List<ShelfDtos.BatchItem> alerts = expiry.alerts(storeId).stream()
                .filter(item -> first.containsKey(item.itm8())).toList();
        Comparator<ShelfDtos.BatchItem> order = Comparator
                .comparing((ShelfDtos.BatchItem item) -> partOf.get(item.itm8()))
                .thenComparing(item -> first.get(item.itm8()), ShelfRoutes.ROUTE)
                .thenComparing(ShelfDtos.BatchItem::expiryDate);
        List<ShelfDtos.BatchItem> sorted = new ArrayList<>(alerts);
        sorted.sort(order);
        List<ShelfDtos.RoundLine> result = new ArrayList<>(sorted.size());
        for (int i = 0; i < sorted.size(); i++) {
            ShelfDtos.BatchItem item = sorted.get(i);
            result.add(new ShelfDtos.RoundLine(item, ShelfRoutes.label(first.get(item.itm8())), i + 1,
                    first.get(item.itm8()).getShelfId()));
        }
        return result;
    }

    // --- Kolektor ---

    @Transactional(readOnly = true)
    public List<ShelfRound> waiting(UUID collectorId) {
        return rounds.findWaiting(collectorId);
    }

    @Transactional
    public List<ShelfDtos.RoundLine> download(UUID storeId, UUID collectorId, UUID id) {
        ShelfRound round = collectorRound(storeId, collectorId, id);
        round.downloaded();
        return lines(storeId, round);
    }

    @Transactional
    public void finished(UUID storeId, UUID collectorId, UUID id) {
        collectorRound(storeId, collectorId, id).finish();
    }

    /** Autor ruchów z obchodu: osoba, która go wysłała. */
    @Transactional(readOnly = true)
    public UUID author(UUID storeId, UUID collectorId, UUID id) {
        if (id == null) {
            return null;
        }
        return rounds.findInStore(storeId, id).filter(r -> r.getCollectorId().equals(collectorId))
                .map(ShelfRound::getCreatedBy).orElse(null);
    }

    private ShelfRound collectorRound(UUID storeId, UUID collectorId, UUID id) {
        return rounds.findInStore(storeId, id).filter(r -> r.getCollectorId().equals(collectorId))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono obchodu"));
    }

    private ShelfRound round(UUID storeId, UUID id) {
        return rounds.findInStore(storeId, id).orElseThrow(() -> ApiException.notFound("Nie znaleziono obchodu"));
    }

    private List<ShelfDtos.RoundResponse> responses(UUID storeId, List<ShelfRound> list) {
        Map<UUID, String> collectorNames = new HashMap<>();
        collectors.findByStore(storeId).forEach(c -> collectorNames.put(c.getId(), c.getName()));
        Map<UUID, MapElement> elements = map.activeElements(storeId);
        Map<UUID, AisleSegment> segments = map.activeSegments(storeId);
        Map<UUID, String> userNames = new HashMap<>();
        List<ShelfDtos.RoundResponse> result = new ArrayList<>();
        for (ShelfRound round : list) {
            List<String> labels = new ArrayList<>();
            for (ShelfRound.Part part : round.getParts()) {
                AisleSegment segment = part.getSegmentId() == null ? null : segments.get(part.getSegmentId());
                MapElement aisle = elements.get(part.getAisleId());
                labels.add(segment != null ? segment.getName() : aisle != null ? aisle.getName() : "(usunięta)");
            }
            String author = round.getCreatedBy() == null ? null : userNames.computeIfAbsent(round.getCreatedBy(),
                    userId -> users.findById(userId).map(AppUser::getDisplayName).orElse(null));
            result.add(mapper.toRound(round, collectorNames.get(round.getCollectorId()), labels, author));
        }
        return result;
    }

    private static String cut(String text, int max) {
        return text.length() > max ? text.substring(0, max - 1) + "…" : text;
    }
}
