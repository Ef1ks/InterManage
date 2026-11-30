package com.intermanage.backend.shelf.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.shelf.component.ExpiryScoring;
import com.intermanage.backend.shelf.component.ShelfLabelsPdf;
import com.intermanage.backend.shelf.component.ShelfRackPdf;
import com.intermanage.backend.shelf.component.ShelfRoutes;
import com.intermanage.backend.shelf.dto.ShelfDtos;
import com.intermanage.backend.shelf.entity.AisleSegment;
import com.intermanage.backend.shelf.entity.MapElement;
import com.intermanage.backend.shelf.entity.MapElementKind;
import com.intermanage.backend.shelf.entity.Shelf;
import com.intermanage.backend.shelf.entity.ShelfProduct;
import com.intermanage.backend.shelf.mapper.ShelfMapper;
import com.intermanage.backend.shelf.repository.AisleSegmentRepository;
import com.intermanage.backend.shelf.repository.MapElementRepository;
import com.intermanage.backend.shelf.repository.ShelfProductRepository;
import com.intermanage.backend.shelf.repository.ShelfRepository;

/**
 * Mapa sklepu 2D: kreator zapisuje cały układ naraz (id elementów nadaje przeglądarka), półki powstają z liczby
 * półek elementu, a produkty stoją na półkach. Usunięcie elementu zdejmuje jego produkty tym samym znacznikiem czasu,
 * więc „Przywróć” oddaje wszystko naraz.
 */
@Service
public class ShelfMapService {

    private final MapElementRepository elements;
    private final AisleSegmentRepository segments;
    private final ShelfRepository shelves;
    private final ShelfProductRepository shelfProducts;
    private final ExpiryService expiry;
    private final ShelfMapper mapper;
    private final ShelfLabelsPdf labelsPdf;
    private final ShelfRackPdf rackPdf;

    public ShelfMapService(MapElementRepository elements, AisleSegmentRepository segments, ShelfRepository shelves,
            ShelfProductRepository shelfProducts, ExpiryService expiry, ShelfMapper mapper, ShelfLabelsPdf labelsPdf,
            ShelfRackPdf rackPdf) {
        this.labelsPdf = labelsPdf;
        this.rackPdf = rackPdf;
        this.elements = elements;
        this.segments = segments;
        this.shelves = shelves;
        this.shelfProducts = shelfProducts;
        this.expiry = expiry;
        this.mapper = mapper;
    }

    // --- Mapa ---

    @Transactional(readOnly = true)
    public ShelfDtos.MapResponse map(UUID storeId) {
        return response(storeId, null);
    }

    private ShelfDtos.MapResponse response(UUID storeId, Instant removedAt) {
        List<MapElement> active = elements.findActive(storeId);
        List<Shelf> activeShelves = active.isEmpty() ? List.of()
                : shelves.findActive(active.stream().map(MapElement::getId).toList());
        Map<UUID, List<ShelfProduct>> onShelf = activeShelves.isEmpty() ? Map.of()
                : shelfProducts.findActiveOnShelves(activeShelves.stream().map(Shelf::getId).toList()).stream()
                        .collect(Collectors.groupingBy(ShelfProduct::getShelfId));
        Map<String, List<ExpiryScoring.Risk>> alerts = new HashMap<>();
        for (ShelfDtos.BatchItem item : expiry.alerts(storeId)) {
            alerts.computeIfAbsent(item.itm8(), k -> new ArrayList<>()).add(item.risk());
        }
        Map<UUID, List<Shelf>> byElement = activeShelves.stream().collect(Collectors.groupingBy(Shelf::getElementId));
        List<ShelfDtos.ElementResponse> result = new ArrayList<>();
        for (MapElement element : active) {
            List<ShelfDtos.ShelfSummary> summaries = new ArrayList<>();
            for (Shelf shelf : byElement.getOrDefault(element.getId(), List.of())) {
                List<ShelfProduct> items = onShelf.getOrDefault(shelf.getId(), List.of());
                int alertCount = 0;
                ExpiryScoring.Risk worst = null;
                for (ShelfProduct item : items) {
                    for (ExpiryScoring.Risk risk : alerts.getOrDefault(item.getItm8(), List.of())) {
                        alertCount++;
                        worst = worse(worst, risk);
                    }
                }
                summaries.add(new ShelfDtos.ShelfSummary(shelf.getId(), shelf.getCode(), shelf.getPosition(),
                        items.size(), alertCount, worst));
            }
            result.add(mapper.toElement(element, summaries));
        }
        return new ShelfDtos.MapResponse(result, segments.findActive(storeId).stream().map(mapper::toSegment).toList(),
                removedAt);
    }

    private static ExpiryScoring.Risk worse(ExpiryScoring.Risk a, ExpiryScoring.Risk b) {
        if (a == null) {
            return b;
        }
        if (b == null) {
            return a;
        }
        return a.ordinal() <= b.ordinal() ? a : b;
    }

    @Transactional
    public ShelfDtos.MapResponse save(UUID storeId, ShelfDtos.MapRequest request, UUID userId) {
        // Jedna chwila usunięcia dla całego zapisu (do „Przywróć”), z dokładnością bazy.
        Instant now = Instant.now().truncatedTo(ChronoUnit.MICROS);
        Map<UUID, ShelfDtos.ElementRequest> incoming = new HashMap<>();
        for (ShelfDtos.ElementRequest element : request.elements()) {
            if (incoming.put(element.id(), element) != null) {
                throw ApiException.badRequest("Element mapy jest dwa razy");
            }
        }
        Map<UUID, MapElement> existing = elements.findAllById(incoming.keySet()).stream()
                .collect(Collectors.toMap(MapElement::getId, Function.identity()));
        for (MapElement element : existing.values()) {
            if (!element.getStoreId().equals(storeId)) {
                throw ApiException.conflict("Element mapy należy do innego sklepu");
            }
            if (element.getKind() != incoming.get(element.getId()).kind()) {
                throw ApiException.badRequest("Nie można zmienić rodzaju elementu „" + element.getName() + "”");
            }
        }
        Set<UUID> aisles = request.elements().stream().filter(e -> e.kind() == MapElementKind.AISLE)
                .map(ShelfDtos.ElementRequest::id).collect(Collectors.toSet());
        Map<UUID, ShelfDtos.SegmentDto> incomingSegments = new HashMap<>();
        for (ShelfDtos.SegmentDto segment : request.segments()) {
            if (!aisles.contains(segment.aisleId())) {
                throw ApiException.badRequest("Odcinek „" + segment.name() + "” nie ma alejki na mapie");
            }
            incomingSegments.put(segment.id(), segment);
        }
        boolean removed = false;

        // 1. Usunięte elementy i odcinki: znacznik, półki i produkty z tą samą chwilą.
        for (MapElement element : elements.findActive(storeId)) {
            if (!incoming.containsKey(element.getId())) {
                removeElement(element, now, userId);
                removed = true;
            }
        }
        for (AisleSegment segment : segments.findActive(storeId)) {
            if (!incomingSegments.containsKey(segment.getId())) {
                segment.delete(now, userId);
                removed = true;
            }
        }
        elements.flush();

        // 2. Elementy: najpierw alejki (inne wskazują na nie), odcinki po nich.
        List<ShelfDtos.ElementRequest> ordered = new ArrayList<>(request.elements());
        ordered.sort(Comparator.comparing(e -> e.kind() == MapElementKind.AISLE ? 0 : 1));
        Map<UUID, MapElement> saved = new HashMap<>();
        for (ShelfDtos.ElementRequest item : ordered) {
            MapElement element = existing.get(item.id());
            if (element == null) {
                element = new MapElement(item.id(), storeId, item.kind(),
                        item.kind().holdsProducts() ? code('R') : null, userId);
            } else if (element.getDeletedAt() != null) {
                element.restore();
            }
            UUID aisleId = item.kind().holdsProducts() && item.aisleId() != null && aisles.contains(item.aisleId())
                    ? item.aisleId() : null;
            UUID currentSegment = element.getSegmentId() != null && incomingSegments.containsKey(element.getSegmentId())
                    ? element.getSegmentId() : null;
            element.place(item.name().strip(), item.x(), item.y(), item.length(), item.width(), item.rotation(),
                    shelfCount(item), item.color(), aisleId, currentSegment, item.routeOrder());
            saved.put(item.id(), elements.save(element));
        }
        elements.flush();
        Map<UUID, AisleSegment> existingSegments = segments.findAllById(incomingSegments.keySet()).stream()
                .collect(Collectors.toMap(AisleSegment::getId, Function.identity()));
        for (ShelfDtos.SegmentDto item : incomingSegments.values()) {
            AisleSegment segment = existingSegments.get(item.id());
            if (segment != null && !segment.getStoreId().equals(storeId)) {
                throw ApiException.conflict("Odcinek należy do innego sklepu");
            }
            if (segment == null) {
                segment = new AisleSegment(item.id(), storeId);
            } else if (segment.getDeletedAt() != null) {
                segment.restore();
            }
            segment.change(item.aisleId(), item.name().strip(), item.position());
            segments.save(segment);
        }
        segments.flush();
        for (ShelfDtos.ElementRequest item : ordered) {
            MapElement element = saved.get(item.id());
            UUID segmentId = item.segmentId() != null && incomingSegments.containsKey(item.segmentId())
                    && element.getAisleId() != null
                    && incomingSegments.get(item.segmentId()).aisleId().equals(element.getAisleId())
                    ? item.segmentId() : null;
            if (!java.util.Objects.equals(segmentId, element.getSegmentId())) {
                element.place(element.getName(), element.getX(), element.getY(), element.getLength(),
                        element.getWidth(), element.getRotation(), element.getShelfCount(), element.getColor(),
                        element.getAisleId(), segmentId, element.getRouteOrder());
            }
        }
        elements.flush();

        // 3. Półki z liczby półek: brakujące dochodzą, nadmiarowe znikają tylko puste.
        List<MapElement> holders = saved.values().stream().filter(e -> e.getKind().holdsProducts()).toList();
        Map<UUID, List<Shelf>> current = holders.isEmpty() ? Map.of()
                : shelves.findActive(holders.stream().map(MapElement::getId).toList()).stream()
                        .collect(Collectors.groupingBy(Shelf::getElementId));
        for (MapElement element : holders) {
            List<Shelf> list = current.getOrDefault(element.getId(), List.of());
            Set<Integer> positions = list.stream().map(Shelf::getPosition).collect(Collectors.toSet());
            List<Shelf> extra = list.stream().filter(s -> s.getPosition() > element.getShelfCount()).toList();
            if (!extra.isEmpty()) {
                List<ShelfProduct> stillThere = shelfProducts.findActiveOnShelves(
                        extra.stream().map(Shelf::getId).toList());
                if (!stillThere.isEmpty()) {
                    throw ApiException.conflict("„" + element.getName() + "”: na półkach powyżej "
                            + element.getShelfCount() + " są produkty, najpierw je zdejmij albo przenieś");
                }
                extra.forEach(shelf -> shelf.delete(now));
            }
            for (int position = 1; position <= element.getShelfCount(); position++) {
                if (!positions.contains(position)) {
                    shelves.save(new Shelf(element.getId(), position, code('P')));
                }
            }
        }
        shelves.flush();
        return response(storeId, removed ? now : null);
    }

    /**
     * Etykiety z kodami po kolei na trasie obchodu: regał z opisem numeracji półek (półkę wybiera się potem cyfrą na
     * kolektorze), a z {@code withShelves} też każda jego półka albo część. Paleta jednotowarowa ma jedną naklejkę
     * (kod swojej jedynej półki) w obu wariantach. Bez wskazania wszystkie regały i palety; wskazana alejka daje
     * wszystko, co w niej stoi.
     */
    @Transactional(readOnly = true)
    public byte[] labels(UUID storeId, List<UUID> ids, boolean withShelves) {
        List<MapElement> active = elements.findActive(storeId);
        Map<UUID, MapElement> byId = active.stream().collect(Collectors.toMap(MapElement::getId, Function.identity()));
        List<MapElement> chosen = active.stream()
                .filter(element -> element.getKind().holdsProducts())
                .filter(element -> ids == null || ids.isEmpty() || ids.contains(element.getId())
                        || (element.getAisleId() != null && ids.contains(element.getAisleId())))
                .sorted(Comparator
                        .comparing((MapElement element) -> element.getAisleId() == null ? Integer.MAX_VALUE
                                : byId.containsKey(element.getAisleId())
                                        ? byId.get(element.getAisleId()).getRouteOrder() : Integer.MAX_VALUE)
                        .thenComparing(MapElement::getRouteOrder)
                        .thenComparing(MapElement::getName))
                .toList();
        if (chosen.isEmpty()) {
            throw ApiException.badRequest("Nie ma regałów ani palet do wydruku");
        }
        Map<UUID, List<Shelf>> byElement = shelves.findActive(chosen.stream().map(MapElement::getId).toList())
                .stream().collect(Collectors.groupingBy(Shelf::getElementId));
        List<ShelfLabelsPdf.Label> labels = new ArrayList<>();
        for (MapElement element : chosen) {
            MapElement aisle = element.getAisleId() == null ? null : byId.get(element.getAisleId());
            String top = aisle == null ? null : aisle.getName();
            List<Shelf> own = byElement.getOrDefault(element.getId(), List.of());
            if (element.getKind() != MapElementKind.PALLET && element.getCode() != null) {
                labels.add(new ShelfLabelsPdf.Label(top, element.getName(), element.getCode(),
                        numbering(element.getKind(), own.size())));
            }
            for (Shelf shelf : own) {
                if (shelf.getCode() == null || (!withShelves && element.getKind() != MapElementKind.PALLET)) {
                    continue;
                }
                String title = switch (element.getKind()) {
                    case RACK -> element.getName() + " · półka " + shelf.getPosition();
                    case SPLIT_PALLET -> element.getName() + " · część " + shelf.getPosition();
                    default -> element.getName();
                };
                labels.add(new ShelfLabelsPdf.Label(top, title, shelf.getCode()));
            }
        }
        return labelsPdf.pdf(labels);
    }

    /** Dopisek na naklejce regału: ile półek i jak liczone (od dołu, jak {@link Shelf#getPosition()}). */
    private static String numbering(MapElementKind kind, int count) {
        if (count <= 1) {
            return null;
        }
        if (kind == MapElementKind.SPLIT_PALLET) {
            return count + " części · wybierz cyfrą 1-" + count;
        }
        return count + " " + (count < 5 ? "półki" : "półek") + " · 1 = dół, " + count + " = góra";
    }

    /** Wydruk regału albo palety: plik i nazwa do pobrania. */
    public record RackPrint(byte[] pdf, String fileName) {
    }

    /** Jak wygląda regał i co stoi na każdej półce (z krótkimi terminami), do wydruku. */
    @Transactional(readOnly = true)
    public RackPrint rackPrint(UUID storeId, UUID elementId) {
        MapElement element = elements.findById(elementId)
                .filter(e -> e.getStoreId().equals(storeId) && e.getDeletedAt() == null && e.getKind().holdsProducts())
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono regału"));
        MapElement aisle = element.getAisleId() == null ? null
                : elements.findById(element.getAisleId()).filter(e -> e.getDeletedAt() == null).orElse(null);
        Map<String, ExpiryScoring.Risk> risks = alertRisks(storeId);
        List<ShelfRackPdf.ShelfPrint> list = new ArrayList<>();
        for (Shelf shelf : shelves.findActive(List.of(elementId)).stream()
                .sorted(Comparator.comparingInt(Shelf::getPosition)).toList()) {
            list.add(new ShelfRackPdf.ShelfPrint(shelf.getPosition(), shelf.getCode(),
                    shelfProducts.findOnShelf(storeId, shelf.getId()).stream()
                            .map(row -> withRisk(mapper.toShelfItem(row), risks.get(row.getItm8()))).toList()));
        }
        String kind = switch (element.getKind()) {
            case RACK -> "Regał";
            case SPLIT_PALLET -> "Paleta";
            default -> "Paleta";
        };
        String word = element.getKind() == MapElementKind.SPLIT_PALLET ? "Część" : "Półka";
        String name = element.getName().toLowerCase().startsWith(kind.toLowerCase().substring(0, 4))
                ? element.getName() : kind + " " + element.getName();
        byte[] pdf = rackPdf.pdf(new ShelfRackPdf.RackPrint(name, kind, aisle == null ? null : aisle.getName(),
                element.getCode(), word, list, java.time.LocalDateTime.now(StoreTime.ZONE)));
        String file = name.replaceAll("[^\\p{L}\\p{N}]+", "-").replaceAll("^-|-$", "")
                .toLowerCase() + ".pdf";
        return new RackPrint(pdf, file);
    }

    /** Kod do naklejenia: litera (R regał, P półka) i 6 cyfr ze wspólnej sekwencji. */
    private String code(char prefix) {
        return prefix + String.format("%06d", elements.nextCode());
    }

    private static int shelfCount(ShelfDtos.ElementRequest item) {
        return switch (item.kind()) {
            case PALLET -> 1;
            case RACK, SPLIT_PALLET -> Math.max(1, item.shelfCount());
            default -> 0;
        };
    }

    private void removeElement(MapElement element, Instant at, UUID userId) {
        element.delete(at, userId);
        List<Shelf> list = shelves.findActive(List.of(element.getId()));
        if (!list.isEmpty()) {
            for (ShelfProduct product : shelfProducts.findActiveOnShelves(list.stream().map(Shelf::getId).toList())) {
                product.remove(at, userId, ShelfProduct.REMOVED);
            }
            list.forEach(shelf -> shelf.delete(at));
        }
    }

    /** „Przywróć” po zapisie, który usunął elementy: elementy, ich półki, produkty i odcinki z tej chwili. */
    @Transactional
    public ShelfDtos.MapResponse restore(UUID storeId, Instant at) {
        List<MapElement> removed = elements.findDeletedAt(storeId, at);
        for (AisleSegment segment : segments.findDeletedAt(storeId, at)) {
            segment.restore();
        }
        removed.forEach(MapElement::restore);
        if (!removed.isEmpty()) {
            List<UUID> ids = removed.stream().map(MapElement::getId).toList();
            List<Shelf> removedShelves = shelves.findDeletedAt(ids, at);
            removedShelves.forEach(Shelf::restore);
            shelves.flush();
            if (!removedShelves.isEmpty()) {
                for (ShelfProduct product : shelfProducts.findRemovedAt(
                        removedShelves.stream().map(Shelf::getId).toList(), at)) {
                    if (shelfProducts.findActive(product.getShelfId(), product.getItm8()).isEmpty()) {
                        product.restore();
                    }
                }
            }
        }
        elements.flush();
        return response(storeId, null);
    }

    // --- Produkty na półkach ---

    @Transactional(readOnly = true)
    public ShelfDtos.ShelfProducts products(UUID storeId, UUID shelfId) {
        Shelf shelf = shelf(storeId, shelfId);
        MapElement element = elements.findById(shelf.getElementId()).orElseThrow();
        Map<String, ExpiryScoring.Risk> risks = alertRisks(storeId);
        return new ShelfDtos.ShelfProducts(shelf.getId(), element.getId(), element.getName(), shelf.getPosition(),
                shelfProducts.findOnShelf(storeId, shelfId).stream()
                        .map(row -> withRisk(mapper.toShelfItem(row), risks.get(row.getItm8()))).toList());
    }

    private static ShelfDtos.ShelfItem withRisk(ShelfDtos.ShelfItem item, ExpiryScoring.Risk risk) {
        return new ShelfDtos.ShelfItem(item.id(), item.shelfId(), item.itm8(), item.ean(), item.name(), item.brand(),
                item.subfamilyCode(), item.subfamilyName(), item.stock(), item.openBatches(), item.nearestExpiry(),
                risk);
    }

    /** Najgorszy alert (partia w oknie alertu, czyli krótki termin) każdego artykułu sklepu. */
    private Map<String, ExpiryScoring.Risk> alertRisks(UUID storeId) {
        Map<String, ExpiryScoring.Risk> risks = new HashMap<>();
        for (ShelfDtos.BatchItem item : expiry.alerts(storeId)) {
            risks.merge(item.itm8(), item.risk(), ShelfMapService::worse);
        }
        return risks;
    }

    /** Kilka artykułów na półkę naraz (zaznaczone w wyszukiwarce); te, które już tam stoją, są pominięte. */
    @Transactional
    public ShelfDtos.ProductsChange addMany(UUID storeId, UUID shelfId, List<String> rawItm8s, UUID userId) {
        shelf(storeId, shelfId);
        List<UUID> ids = new ArrayList<>();
        int skipped = 0;
        for (String itm8 : rawItm8s.stream().map(raw -> expiry.catalogItm8(storeId, raw)).distinct().toList()) {
            if (shelfProducts.findActive(shelfId, itm8).isPresent()) {
                skipped++;
                continue;
            }
            ids.add(shelfProducts.save(new ShelfProduct(storeId, shelfId, itm8, userId)).getId());
        }
        shelfProducts.flush();
        return new ShelfDtos.ProductsChange(ids, skipped);
    }

    /** Gdzie w sklepie stoją wskazane artykuły (wyszukiwarka półki: stojące już na półkach idą na dół listy). */
    @Transactional(readOnly = true)
    public List<ShelfDtos.Placement> placements(UUID storeId, List<String> itm8s) {
        return shelfProducts.findLocations(storeId, itm8s.stream().distinct().toList()).stream()
                .sorted(ShelfRoutes.ROUTE)
                .map(row -> new ShelfDtos.Placement(row.getProductId(), row.getItm8(), ShelfRoutes.location(row)))
                .toList();
    }

    /** Wszystkie artykuły z wybranych nomenklatur jako punkt wyjścia; potem pracownik zdejmuje, czego nie ma. */
    @Transactional
    public ShelfDtos.ProductsChange addFromNomenclatures(UUID storeId, UUID shelfId, List<String> codes,
            UUID userId) {
        shelf(storeId, shelfId);
        String[] patterns = codes.stream().distinct().map(code -> code + "%").toArray(String[]::new);
        List<UUID> ids = new ArrayList<>();
        for (String itm8 : shelfProducts.findNomenclatureCandidates(storeId, shelfId, patterns)) {
            ids.add(shelfProducts.save(new ShelfProduct(storeId, shelfId, itm8, userId)).getId());
        }
        shelfProducts.flush();
        return new ShelfDtos.ProductsChange(ids, 0);
    }

    @Transactional
    public ShelfDtos.ProductsChange add(UUID storeId, UUID shelfId, String rawItm8, UUID userId) {
        shelf(storeId, shelfId);
        String itm8 = expiry.catalogItm8(storeId, rawItm8);
        if (shelfProducts.findActive(shelfId, itm8).isPresent()) {
            return new ShelfDtos.ProductsChange(List.of(), 1);
        }
        UUID id = shelfProducts.saveAndFlush(new ShelfProduct(storeId, shelfId, itm8, userId)).getId();
        return new ShelfDtos.ProductsChange(List.of(id), 0);
    }

    @Transactional
    public ShelfDtos.ProductsChange remove(UUID storeId, List<UUID> ids, UUID userId) {
        Instant now = Instant.now();
        List<ShelfProduct> list = shelfProducts.findActive(storeId, ids);
        list.forEach(product -> product.remove(now, userId, ShelfProduct.REMOVED));
        shelfProducts.flush();
        return new ShelfDtos.ProductsChange(list.stream().map(ShelfProduct::getId).toList(), ids.size() - list.size());
    }

    /** Wyczyszczenie całej półki (np. przeniesiona w całości): wszystko zdjęte jedną chwilą, do przywrócenia. */
    @Transactional
    public ShelfDtos.ProductsChange clear(UUID storeId, UUID shelfId, UUID userId) {
        shelf(storeId, shelfId);
        Instant now = Instant.now();
        List<ShelfProduct> list = shelfProducts.findActiveOnShelves(List.of(shelfId));
        list.forEach(product -> product.remove(now, userId, ShelfProduct.REMOVED));
        shelfProducts.flush();
        return new ShelfDtos.ProductsChange(list.stream().map(ShelfProduct::getId).toList(), 0);
    }

    /** Zdjęcie artykułu z półki po ITM8 (skan na kolektorze). */
    @Transactional
    public ShelfDtos.ProductsChange removeItm8(UUID storeId, UUID shelfId, String rawItm8, UUID userId) {
        shelf(storeId, shelfId);
        String itm8 = expiry.catalogItm8(storeId, rawItm8);
        var product = shelfProducts.findActive(shelfId, itm8);
        product.ifPresent(found -> found.remove(Instant.now(), userId, ShelfProduct.REMOVED));
        shelfProducts.flush();
        return new ShelfDtos.ProductsChange(product.map(found -> List.of(found.getId())).orElse(List.of()),
                product.isPresent() ? 0 : 1);
    }

    @Transactional
    public ShelfDtos.ProductsChange restoreProducts(UUID storeId, List<UUID> ids) {
        List<UUID> restored = new ArrayList<>();
        int skipped = 0;
        for (ShelfProduct product : shelfProducts.findRemoved(storeId, ids)) {
            boolean shelfActive = shelves.findById(product.getShelfId()).filter(s -> s.getDeletedAt() == null)
                    .isPresent();
            if (shelfActive && shelfProducts.findActive(product.getShelfId(), product.getItm8()).isEmpty()) {
                product.restore();
                shelfProducts.flush();
                restored.add(product.getId());
            } else {
                skipped++;
            }
        }
        return new ShelfDtos.ProductsChange(restored, skipped);
    }

    /** Przeniesienie na dowolną półkę, bez względu na nomenklaturę. Cofnięcie = przeniesienie z powrotem. */
    @Transactional
    public ShelfDtos.ProductsChange move(UUID storeId, List<UUID> ids, UUID targetShelfId, UUID userId) {
        shelf(storeId, targetShelfId);
        Instant now = Instant.now();
        List<UUID> moved = new ArrayList<>();
        int skipped = 0;
        for (ShelfProduct product : shelfProducts.findActive(storeId, ids)) {
            if (product.getShelfId().equals(targetShelfId)) {
                skipped++;
                continue;
            }
            product.remove(now, userId, ShelfProduct.MOVED);
            var there = shelfProducts.findActive(targetShelfId, product.getItm8());
            if (there.isPresent()) {
                moved.add(there.get().getId());
                skipped++;
            } else {
                shelfProducts.flush();
                moved.add(shelfProducts.saveAndFlush(new ShelfProduct(storeId, targetShelfId, product.getItm8(),
                        userId)).getId());
            }
        }
        shelfProducts.flush();
        return new ShelfDtos.ProductsChange(moved, skipped);
    }

    /**
     * Zamiana miejscami dwóch regałów albo palet (paleta przejechała z X na Y, a stojąca tam na X): każdy dostaje
     * środek, obrót, alejkę, odcinek i kolejność w obchodzie drugiego, a wymiary, kody i towar zostają przy nim.
     * Cofnięcie = ta sama zamiana jeszcze raz.
     */
    @Transactional
    public ShelfDtos.MapResponse swapElements(UUID storeId, UUID firstId, UUID secondId) {
        if (firstId.equals(secondId)) {
            throw ApiException.badRequest("Wybierz dwa różne elementy");
        }
        MapElement first = productElement(storeId, firstId);
        MapElement second = productElement(storeId, secondId);
        int firstCenterX = first.getX() * 2 + first.getLength();
        int firstCenterY = first.getY() * 2 + first.getWidth();
        int secondCenterX = second.getX() * 2 + second.getLength();
        int secondCenterY = second.getY() * 2 + second.getWidth();
        int firstRotation = first.getRotation();
        UUID firstAisle = first.getAisleId();
        UUID firstSegment = first.getSegmentId();
        int firstOrder = first.getRouteOrder();
        first.moveTo(Math.round((secondCenterX - first.getLength()) / 2f),
                Math.round((secondCenterY - first.getWidth()) / 2f), second.getRotation(), second.getAisleId(),
                second.getSegmentId(), second.getRouteOrder());
        second.moveTo(Math.round((firstCenterX - second.getLength()) / 2f),
                Math.round((firstCenterY - second.getWidth()) / 2f), firstRotation, firstAisle, firstSegment,
                firstOrder);
        elements.flush();
        return response(storeId, null);
    }

    private MapElement productElement(UUID storeId, UUID id) {
        MapElement element = elements.findById(id)
                .filter(e -> e.getStoreId().equals(storeId) && e.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono elementu mapy"));
        if (!element.getKind().holdsProducts()) {
            throw ApiException.badRequest("Miejscami zamienia się tylko regały i palety");
        }
        return element;
    }

    /**
     * Zamiana zawartości dwóch półek (też z różnych regałów): produkty z pierwszej idą na drugą i odwrotnie,
     * artykuł stojący na obu zostaje na obu. Cofnięcie = ta sama zamiana jeszcze raz.
     */
    @Transactional
    public ShelfDtos.ShelfSwap swapShelves(UUID storeId, UUID firstId, UUID secondId, UUID userId) {
        if (firstId.equals(secondId)) {
            throw ApiException.badRequest("Wybierz dwie różne półki");
        }
        shelf(storeId, firstId);
        shelf(storeId, secondId);
        List<ShelfProduct> onFirst = shelfProducts.findActiveOnShelves(List.of(firstId));
        List<ShelfProduct> onSecond = shelfProducts.findActiveOnShelves(List.of(secondId));
        Set<String> firstItm8s = onFirst.stream().map(ShelfProduct::getItm8).collect(Collectors.toSet());
        Set<String> secondItm8s = onSecond.stream().map(ShelfProduct::getItm8).collect(Collectors.toSet());
        List<ShelfProduct> toSecond = onFirst.stream().filter(p -> !secondItm8s.contains(p.getItm8())).toList();
        List<ShelfProduct> toFirst = onSecond.stream().filter(p -> !firstItm8s.contains(p.getItm8())).toList();
        Instant now = Instant.now();
        toSecond.forEach(product -> product.remove(now, userId, ShelfProduct.MOVED));
        toFirst.forEach(product -> product.remove(now, userId, ShelfProduct.MOVED));
        shelfProducts.flush();
        toSecond.forEach(product -> shelfProducts.save(new ShelfProduct(storeId, secondId, product.getItm8(), userId)));
        toFirst.forEach(product -> shelfProducts.save(new ShelfProduct(storeId, firstId, product.getItm8(), userId)));
        shelfProducts.flush();
        return new ShelfDtos.ShelfSwap(toSecond.size(), toFirst.size());
    }

    @Transactional(readOnly = true)
    public List<ShelfDtos.Location> locations(UUID storeId, String rawItm8) {
        String itm8 = expiry.catalogItm8(storeId, rawItm8);
        return shelfProducts.findLocations(storeId, List.of(itm8)).stream().sorted(ShelfRoutes.ROUTE)
                .map(ShelfRoutes::location).toList();
    }

    private Shelf shelf(UUID storeId, UUID shelfId) {
        Shelf shelf = shelves.findById(shelfId).filter(s -> s.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono półki"));
        elements.findById(shelf.getElementId())
                .filter(e -> e.getStoreId().equals(storeId) && e.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono półki"));
        return shelf;
    }

    /** Mapa dla kolektora: elementy, półki z kodami i produkty na półkach. */
    public record Structure(List<MapElement> elements, List<Shelf> shelves,
            List<ShelfProductRepository.CollectorItemRow> items) {
    }

    @Transactional(readOnly = true)
    public Structure structure(UUID storeId) {
        List<MapElement> active = elements.findActive(storeId);
        List<Shelf> activeShelves = active.isEmpty() ? List.of()
                : shelves.findActive(active.stream().map(MapElement::getId).toList());
        return new Structure(active, activeShelves, shelfProducts.findCollectorItems(storeId));
    }

    /** Elementy obchodu: alejki i odcinki w kolejności. */
    @Transactional(readOnly = true)
    public Map<UUID, MapElement> activeElements(UUID storeId) {
        return elements.findActive(storeId).stream().collect(Collectors.toMap(MapElement::getId, Function.identity()));
    }

    @Transactional(readOnly = true)
    public Map<UUID, AisleSegment> activeSegments(UUID storeId) {
        return segments.findActive(storeId).stream()
                .collect(Collectors.toMap(AisleSegment::getId, Function.identity()));
    }
}
