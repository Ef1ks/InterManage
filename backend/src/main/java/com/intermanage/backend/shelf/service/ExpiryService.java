package com.intermanage.backend.shelf.service;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.basedelivery.entity.BaseDelivery;
import com.intermanage.backend.basedelivery.entity.BaseDeliveryLine;
import com.intermanage.backend.basedelivery.repository.BaseDeliveryRepository;
import com.intermanage.backend.basedelivery.service.BaseDeliveryService.BaseDeliverySaved;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.shelf.component.ExpiryScoring;
import com.intermanage.backend.shelf.component.ShelfRoutes;
import com.intermanage.backend.shelf.dto.ShelfDtos;
import com.intermanage.backend.shelf.dto.ShelfDtos.BatchAction;
import com.intermanage.backend.shelf.entity.AlertRule;
import com.intermanage.backend.shelf.entity.BatchMovement;
import com.intermanage.backend.shelf.entity.BatchSource;
import com.intermanage.backend.shelf.entity.BatchStatus;
import com.intermanage.backend.shelf.entity.MovementReason;
import com.intermanage.backend.shelf.entity.ProductBatch;
import com.intermanage.backend.shelf.entity.ShelfSettings;
import com.intermanage.backend.shelf.mapper.ShelfMapper;
import com.intermanage.backend.shelf.repository.AlertRuleRepository;
import com.intermanage.backend.shelf.repository.BatchMovementRepository;
import com.intermanage.backend.shelf.repository.ProductBatchRepository;
import com.intermanage.backend.shelf.repository.ProductBatchRepository.BatchRow;
import com.intermanage.backend.shelf.repository.ShelfProductRepository;
import com.intermanage.backend.shelf.repository.ShelfProductRepository.LocationRow;
import com.intermanage.backend.shelf.repository.ShelfSettingsRepository;

/**
 * Partie z datami ważności (Zero-Trust): partia powstaje z dostawy z bazy (Data_DLV) albo przy wyłożeniu, a zamyka ją
 * tylko człowiek (brak na półce, strata). Stan magazynowy z kartoteki niczego nie zamyka. Lista obchodu bierze partie
 * w oknie alertu z wskaźnikiem ze sprzedaży ({@link ExpiryScoring}) i kolejnością z mapy ({@link ShelfRoutes}).
 */
@Service
public class ExpiryService {

    private static final Logger log = LoggerFactory.getLogger(ExpiryService.class);
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    /** Daty z pliku bazy spoza tego okna to błędy (0000-00-00, 2099…), nie terminy. */
    private static final int MAX_DAYS_AHEAD = 3 * 365;

    private final ProductBatchRepository batches;
    private final BatchMovementRepository movements;
    private final AlertRuleRepository rules;
    private final ShelfSettingsRepository settings;
    private final ShelfProductRepository shelfProducts;
    private final ProductRepository products;
    private final NomenclatureRepository nomenclatures;
    private final BaseDeliveryRepository baseDeliveries;
    private final ShelfFeatureService features;
    private final ShelfMapper mapper;

    public ExpiryService(ProductBatchRepository batches, BatchMovementRepository movements, AlertRuleRepository rules,
            ShelfSettingsRepository settings, ShelfProductRepository shelfProducts, ProductRepository products,
            NomenclatureRepository nomenclatures, BaseDeliveryRepository baseDeliveries, ShelfFeatureService features,
            ShelfMapper mapper) {
        this.batches = batches;
        this.movements = movements;
        this.rules = rules;
        this.settings = settings;
        this.shelfProducts = shelfProducts;
        this.products = products;
        this.nomenclatures = nomenclatures;
        this.baseDeliveries = baseDeliveries;
        this.features = features;
        this.mapper = mapper;
    }

    /** Kto i skąd zmienia partię: osoba w przeglądarce albo kolektor (z osobą, która wysłała obchód). */
    public record Actor(UUID userId, UUID collectorId, UUID clientId, Instant at) {

        public static Actor user(UUID userId) {
            return new Actor(userId, null, null, Instant.now());
        }
    }

    /** Reguły dni alertu sklepu. */
    public record RuleSet(Map<String, ExpiryScoring.Rule> byItm8, Map<String, ExpiryScoring.Rule> byCode,
            int defaultDays) {

        public ExpiryScoring.Rule of(String itm8, String subfamilyCode) {
            return ExpiryScoring.rule(itm8, subfamilyCode, byItm8, byCode, defaultDays);
        }
    }

    // --- Lista partii ---

    @Transactional(readOnly = true)
    public ShelfDtos.BatchList open(UUID storeId) {
        return list(storeId, batches.findOpenRows(storeId));
    }

    @Transactional(readOnly = true)
    public ShelfDtos.BatchList closed(UUID storeId) {
        return list(storeId, batches.findRecentClosedRows(storeId));
    }

    private ShelfDtos.BatchList list(UUID storeId, List<BatchRow> rows) {
        return new ShelfDtos.BatchList(today(), batches.findLastSaleDate(storeId), items(storeId, rows));
    }

    /** Partie w oknie alertu (do mapy i obchodu). */
    @Transactional(readOnly = true)
    public List<ShelfDtos.BatchItem> alerts(UUID storeId) {
        return items(storeId, batches.findOpenRows(storeId)).stream().filter(ShelfDtos.BatchItem::inAlert).toList();
    }

    List<ShelfDtos.BatchItem> items(UUID storeId, List<BatchRow> rows) {
        if (rows.isEmpty()) {
            return List.of();
        }
        RuleSet ruleSet = ruleSet(storeId);
        Map<String, LocationRow> locations = ShelfRoutes.firstByItm8(
                shelfProducts.findLocations(storeId, rows.stream().map(BatchRow::getItm8).distinct().toList()));
        LocalDate today = today();
        List<ShelfDtos.BatchItem> result = new ArrayList<>(rows.size());
        for (BatchRow row : rows) {
            result.add(item(row, ruleSet, locations.get(row.getItm8()), today));
        }
        return result;
    }

    private static ShelfDtos.BatchItem item(BatchRow row, RuleSet ruleSet, LocationRow location, LocalDate today) {
        BatchStatus status = BatchStatus.valueOf(row.getStatus());
        int alertDays = ruleSet.of(row.getItm8(), row.getSubfamilyCode()).alertDays();
        boolean inAlert = ExpiryScoring.inAlert(status, row.getExpiryDate(), alertDays, today);
        BigDecimal score = ExpiryScoring.score(row.getSold(), row.getCurrentQty(), row.getLegacyQty());
        return new ShelfDtos.BatchItem(row.getId(), row.getItm8(), row.getEan(), row.getName(), row.getBrand(),
                row.getSubfamilyCode(), row.getStock(), row.getExpiryDate(),
                ChronoUnit.DAYS.between(today, row.getExpiryDate()), row.getInitialQty(), row.getCurrentQty(),
                row.getLegacyQty(), status, BatchSource.valueOf(row.getSource()), row.getConfirmedAt() != null,
                row.getSalesFrom(), row.getSold(), score, inAlert ? ExpiryScoring.risk(score) : null, inAlert,
                status.isOpen() && row.getExpiryDate().isBefore(today), alertDays, ShelfRoutes.location(location),
                row.getCreatedAt());
    }

    @Transactional(readOnly = true)
    public ShelfDtos.BatchItem one(UUID storeId, UUID id) {
        return items(storeId, batches.findRows(storeId, List.of(id))).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono partii"));
    }

    // --- Wykładanie ---

    @Transactional(readOnly = true)
    public ShelfDtos.BatchCheck check(UUID storeId, String rawItm8) {
        String itm8 = catalogItm8(storeId, rawItm8);
        var product = products.findByStoreIdAndItm8(storeId, itm8).orElse(null);
        ExpiryScoring.Rule rule = ruleSet(storeId).of(itm8, product == null ? null : product.getSubfamilyCode());
        List<ShelfDtos.BatchItem> open = items(storeId, batches.findRows(storeId,
                batches.findOpen(storeId, itm8).stream().map(ProductBatch::getId).toList()));
        LocalDate oldest = open.stream().map(ShelfDtos.BatchItem::expiryDate).min(LocalDate::compareTo).orElse(null);
        return new ShelfDtos.BatchCheck(itm8, product == null ? null : product.getName(), oldest,
                rule.askLegacy() && open.isEmpty(), rule.alertDays(), open);
    }

    @Transactional
    public ShelfDtos.CreatedBatch create(UUID storeId, ShelfDtos.NewBatchRequest request, BatchSource source,
            Actor actor) {
        String itm8 = catalogItm8(storeId, request.itm8());
        checkExpiry(request.expiryDate());
        LocalDate oldest = batches.findOpen(storeId, itm8).stream().map(ProductBatch::getExpiryDate)
                .min(LocalDate::compareTo).orElse(null);
        UUID productId = products.findByStoreIdAndItm8(storeId, itm8).map(p -> p.getId()).orElse(null);
        ProductBatch batch = batches.save(new ProductBatch(storeId, itm8, productId, request.expiryDate(),
                request.quantity(), request.legacyQty(), source, null, null, LocalDate.ofInstant(actor.at(),
                        StoreTime.ZONE), actor.userId()));
        movements.save(new BatchMovement(batch.getId(), request.quantity(), MovementReason.DELIVERY, null,
                BatchStatus.ACTIVE, null, null, null, request.legacyQty() == null ? null
                        : "Stare sztuki na półce: " + request.legacyQty().stripTrailingZeros().toPlainString(),
                actor.userId(), actor.collectorId(), actor.clientId(), actor.at()));
        batches.flush();
        return new ShelfDtos.CreatedBatch(one(storeId, batch.getId()),
                ExpiryScoring.shorterThanShelf(request.expiryDate(), oldest), oldest);
    }

    // --- Akcje na partii ---

    @Transactional
    public ShelfDtos.BatchItem act(UUID storeId, UUID id, ShelfDtos.BatchActionRequest request, Actor actor) {
        ProductBatch batch = batches.findInStore(storeId, id)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono partii"));
        apply(batch, request.action(), request.quantity(), request.expiryDate(), request.note(), actor);
        batches.flush();
        return one(storeId, id);
    }

    void apply(ProductBatch batch, BatchAction action, BigDecimal quantity, LocalDate expiry, String note,
            Actor actor) {
        BatchStatus before = batch.getStatus();
        if (!before.isOpen() && action != BatchAction.CONFIRM) {
            throw ApiException.conflict("Partia jest już zamknięta");
        }
        LocalDate salesFromBefore = null;
        LocalDate expiryBefore = null;
        BigDecimal delta = BigDecimal.ZERO;
        BatchStatus after = before;
        MovementReason reason;
        switch (action) {
            case DEPLETED -> {
                reason = MovementReason.CLOSED_EMPTY;
                after = BatchStatus.DEPLETED;
                delta = batch.getCurrentQty().negate();
            }
            case WRITTEN_OFF -> {
                reason = MovementReason.WASTE;
                after = BatchStatus.WRITTEN_OFF;
                delta = batch.getCurrentQty().negate();
            }
            case DISCOUNTED -> {
                reason = MovementReason.DISCOUNT_APPLIED;
                after = BatchStatus.DISCOUNTED;
            }
            case ADJUST -> {
                if (quantity == null) {
                    throw ApiException.badRequest("Podaj ilość na półce");
                }
                reason = MovementReason.MANUAL_AUDIT;
                delta = quantity.subtract(batch.getCurrentQty());
                // Policzone na półce: od dziś liczymy sprzedaż od nowa, stare sztuki z pytania już nic nie znaczą.
                salesFromBefore = batch.getSalesFrom();
            }
            case CONFIRM -> {
                reason = MovementReason.CONFIRMED;
                if (quantity != null) {
                    delta = quantity.subtract(batch.getCurrentQty());
                }
                if (expiry != null && !expiry.equals(batch.getExpiryDate())) {
                    checkExpiry(expiry);
                    expiryBefore = batch.getExpiryDate();
                }
            }
            default -> throw ApiException.badRequest("Nieznana akcja");
        }
        LocalDate today = LocalDate.ofInstant(actor.at(), StoreTime.ZONE);
        batch.apply(after, delta, salesFromBefore == null ? null : today);
        if (action == BatchAction.ADJUST) {
            batch.clearLegacy();
        }
        if (expiryBefore != null) {
            batch.changeExpiry(expiry);
        }
        if (action == BatchAction.CONFIRM) {
            batch.confirm(true);
        }
        String text = note;
        if (expiryBefore != null) {
            text = join(text, "Data zmieniona z " + DAY.format(expiryBefore));
        }
        movements.save(new BatchMovement(batch.getId(), delta, reason, before, after, salesFromBefore, expiryBefore,
                null, cut(text), actor.userId(), actor.collectorId(), actor.clientId(), actor.at()));
    }

    /** Cofa ostatni ruch partii (toast „Cofnij”): stan, ilość, dzień liczenia sprzedaży i datę sprzed niego. */
    @Transactional
    public ShelfDtos.BatchItem revert(UUID storeId, UUID id, UUID userId) {
        ProductBatch batch = batches.findInStore(storeId, id)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono partii"));
        List<BatchMovement> history = movements.findOfBatch(id);
        List<UUID> reverted = history.stream().map(BatchMovement::getRevertedId).filter(Objects::nonNull).toList();
        BatchMovement last = history.stream()
                .filter(m -> m.getReason() != MovementReason.REVERTED && m.getReason() != MovementReason.DELIVERY
                        && !reverted.contains(m.getId()))
                .findFirst().orElseThrow(() -> ApiException.conflict("Nie ma czego cofnąć"));
        BatchStatus before = batch.getStatus();
        BatchStatus target = last.getStatusBefore() == null ? BatchStatus.ACTIVE : last.getStatusBefore();
        batch.apply(target, last.getDeltaQty().negate(), last.getSalesFromBefore());
        if (last.getExpiryBefore() != null) {
            batch.changeExpiry(last.getExpiryBefore());
        }
        if (last.getReason() == MovementReason.CONFIRMED && batch.getSource() == BatchSource.BASE_DELIVERY) {
            batch.confirm(false);
        }
        movements.save(new BatchMovement(id, last.getDeltaQty().negate(), MovementReason.REVERTED, before, target,
                null, null, last.getId(), null, userId, null, null, Instant.now()));
        batches.flush();
        return one(storeId, id);
    }

    @Transactional(readOnly = true)
    public List<ShelfDtos.Movement> movements(UUID storeId, UUID id) {
        batches.findInStore(storeId, id).orElseThrow(() -> ApiException.notFound("Nie znaleziono partii"));
        return movements.findRows(id).stream().map(mapper::toMovement).toList();
    }

    // --- Dni alertu ---

    @Transactional(readOnly = true)
    public RuleSet ruleSet(UUID storeId) {
        Map<String, ExpiryScoring.Rule> byItm8 = new HashMap<>();
        Map<String, ExpiryScoring.Rule> byCode = new HashMap<>();
        for (AlertRule rule : rules.findActive(storeId)) {
            ExpiryScoring.Rule value = new ExpiryScoring.Rule(rule.getAlertDays(), rule.isAskLegacy());
            if (rule.getItm8() != null) {
                byItm8.put(rule.getItm8(), value);
            } else {
                byCode.put(rule.getCode(), value);
            }
        }
        return new RuleSet(byItm8, byCode, defaultDays(storeId));
    }

    private int defaultDays(UUID storeId) {
        return settings.findById(storeId).map(ShelfSettings::getDefaultAlertDays)
                .orElse(ShelfSettings.DEFAULT_ALERT_DAYS);
    }

    @Transactional(readOnly = true)
    public ShelfDtos.AlertRules alertRules(UUID storeId) {
        List<AlertRule> active = rules.findActive(storeId);
        Map<String, String> names = new HashMap<>();
        nomenclatures.findAllByStore(storeId).forEach(n -> names.put(n.getCode(), n.getName()));
        List<ShelfDtos.AlertRuleResponse> result = new ArrayList<>();
        for (AlertRule rule : active) {
            String name = rule.getCode() != null ? names.get(rule.getCode())
                    : products.findByStoreIdAndItm8(storeId, rule.getItm8()).map(p -> p.getName()).orElse(null);
            result.add(mapper.toRule(rule, name));
        }
        return new ShelfDtos.AlertRules(defaultDays(storeId), result);
    }

    @Transactional
    public ShelfDtos.AlertRules setDefaultDays(UUID storeId, int days, UUID userId) {
        ShelfSettings current = settings.findById(storeId).orElseGet(() -> new ShelfSettings(storeId));
        current.change(days, userId);
        settings.saveAndFlush(current);
        return alertRules(storeId);
    }

    /** Nowa reguła dla tego samego kodu albo artykułu zastępuje poprzednią (znacznik). */
    @Transactional
    public ShelfDtos.AlertRules addRule(UUID storeId, ShelfDtos.AlertRuleRequest request, UUID userId) {
        boolean byCode = request.code() != null && !request.code().isBlank();
        boolean byItm8 = request.itm8() != null && !request.itm8().isBlank();
        if (byCode == byItm8) {
            throw ApiException.badRequest("Podaj nomenklaturę albo artykuł");
        }
        String itm8 = byItm8 ? catalogItm8(storeId, request.itm8()) : null;
        if (byCode && nomenclatures.findByStoreIdAndCodeIn(storeId, List.of(request.code())).isEmpty()) {
            throw ApiException.badRequest("Nie ma takiej nomenklatury w sklepie: " + request.code());
        }
        (byCode ? rules.findActiveByCode(storeId, request.code()) : rules.findActiveByItm8(storeId, itm8))
                .ifPresent(previous -> previous.delete(userId));
        rules.flush();
        rules.saveAndFlush(new AlertRule(storeId, byCode ? request.code() : null, itm8, request.alertDays(),
                request.askLegacy(), userId));
        return alertRules(storeId);
    }

    @Transactional
    public ShelfDtos.AlertRules deleteRule(UUID storeId, UUID id, UUID userId) {
        AlertRule rule = rules.findInStore(storeId, id).filter(r -> r.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono reguły"));
        rule.delete(userId);
        rules.flush();
        return alertRules(storeId);
    }

    @Transactional
    public ShelfDtos.AlertRules restoreRule(UUID storeId, UUID id) {
        AlertRule rule = rules.findInStore(storeId, id).filter(r -> r.getDeletedAt() != null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono reguły"));
        if ((rule.getCode() != null ? rules.findActiveByCode(storeId, rule.getCode())
                : rules.findActiveByItm8(storeId, rule.getItm8())).isPresent()) {
            throw ApiException.conflict("Ten kod ma już inną regułę");
        }
        rule.restore();
        rules.flush();
        return alertRules(storeId);
    }

    // --- Partie z dostawy z bazy ---

    /**
     * Dostawa z bazy ma termin (Data_DLV) przy każdej linii, więc partie powstają same: artykuł, data i ilość
     * przyjęta. Bez potwierdzenia ani zaprzeczenia na kolektorze partia obowiązuje. Ponowne wgranie bonu niczego nie
     * dubluje (klucz: bon, ITM8, data). Owoce i warzywa (1401) pomijamy, bo ich termin w pliku nic nie znaczy.
     */
    @EventListener
    @Transactional
    public void onBaseDelivery(BaseDeliverySaved event) {
        if (!features.isEnabled(event.storeId())) {
            return;
        }
        BaseDelivery delivery = baseDeliveries.findById(event.deliveryId()).orElse(null);
        if (delivery == null) {
            return;
        }
        int created = fromBaseDelivery(event.storeId(), delivery, event.userId());
        if (created > 0) {
            log.info("Partie z dostawy z bazy {} w sklepie {}: {}", delivery.getNumber(), event.storeId(), created);
        }
    }

    int fromBaseDelivery(UUID storeId, BaseDelivery delivery, UUID userId) {
        LocalDate deliveryDate = delivery.getDeliveryDate();
        Map<String, BaseDeliveryLine> first = new LinkedHashMap<>();
        Map<String, BigDecimal> quantities = new LinkedHashMap<>();
        for (BaseDeliveryLine line : delivery.getLines()) {
            LocalDate expiry = line.getBestBefore();
            BigDecimal quantity = line.getQuantity();
            if (expiry == null || quantity == null || quantity.signum() <= 0 || expiry.isBefore(deliveryDate)
                    || expiry.isAfter(deliveryDate.plusDays(MAX_DAYS_AHEAD))
                    || ("14".equals(line.getRegionCode()) && "01".equals(line.getFamilyCode()))) {
                continue;
            }
            String key = line.getItm8() + "|" + (line.getEan() == null ? "" : line.getEan()) + "|" + expiry;
            first.putIfAbsent(key, line);
            quantities.merge(key, quantity, BigDecimal::add);
        }
        if (first.isEmpty()) {
            return 0;
        }
        List<String> keys = new ArrayList<>(first.keySet());
        String[] itm8s = keys.stream().map(k -> first.get(k).getItm8() == null ? "" : first.get(k).getItm8())
                .toArray(String[]::new);
        String[] eans = keys.stream().map(k -> first.get(k).getEan() == null ? "" : first.get(k).getEan())
                .toArray(String[]::new);
        Map<String, ProductBatchRepository.CatalogMatch> matches = new HashMap<>();
        batches.matchCatalog(storeId, keys.toArray(String[]::new), itm8s, eans)
                .forEach(match -> matches.put(match.getKey(), match));
        // Ten sam artykuł z kilku kodów linii (ITM8 bazy i EAN) to jedna partia na datę.
        Map<String, ProductBatch> pending = new LinkedHashMap<>();
        for (String key : keys) {
            ProductBatchRepository.CatalogMatch match = matches.get(key);
            BaseDeliveryLine line = first.get(key);
            String itm8 = match == null || match.getItm8() == null
                    ? padItm8(line.getItm8()) : match.getItm8();
            if (itm8 == null) {
                continue;
            }
            LocalDate expiry = line.getBestBefore();
            String sourceKey = "BL:" + delivery.getNumber() + ":" + itm8 + ":" + expiry;
            ProductBatch existing = pending.get(sourceKey);
            BigDecimal quantity = quantities.get(key);
            if (existing != null) {
                pending.put(sourceKey, new ProductBatch(storeId, itm8, existing.getProductId(), expiry,
                        existing.getInitialQty().add(quantity), null, BatchSource.BASE_DELIVERY, sourceKey,
                        delivery.getId(), deliveryDate, userId));
            } else {
                pending.put(sourceKey, new ProductBatch(storeId, itm8, match == null ? null : match.getProductId(),
                        expiry, quantity, null, BatchSource.BASE_DELIVERY, sourceKey, delivery.getId(), deliveryDate,
                        userId));
            }
        }
        List<String> existing = batches.findExistingSourceKeys(storeId, pending.keySet());
        int created = 0;
        Instant now = Instant.now();
        for (Map.Entry<String, ProductBatch> entry : pending.entrySet()) {
            if (existing.contains(entry.getKey())) {
                continue;
            }
            ProductBatch batch = batches.save(entry.getValue());
            movements.save(new BatchMovement(batch.getId(), batch.getInitialQty(), MovementReason.DELIVERY, null,
                    BatchStatus.ACTIVE, null, null, null, "Dostawa z bazy, bon " + delivery.getNumber(), userId, null,
                    null, now));
            created++;
        }
        batches.flush();
        return created;
    }

    // --- Pomocnicze ---

    String catalogItm8(UUID storeId, String itm8) {
        String value = itm8 == null ? "" : itm8.strip();
        return shelfProducts.findCatalogItm8(storeId, value)
                .orElseThrow(() -> ApiException.badRequest("Nie ma artykułu " + value + " w kartotece sklepu"));
    }

    private static String padItm8(String itm8) {
        if (itm8 == null || !itm8.matches("\\d{1,13}")) {
            return null;
        }
        return "0".repeat(13 - itm8.length()) + itm8;
    }

    private void checkExpiry(LocalDate date) {
        LocalDate today = today();
        if (date.isBefore(today.minusYears(1)) || date.isAfter(today.plusDays(MAX_DAYS_AHEAD))) {
            throw ApiException.badRequest("Nieprawidłowa data ważności: " + DAY.format(date));
        }
    }

    static LocalDate today() {
        return LocalDate.now(StoreTime.ZONE);
    }

    private static String join(String a, String b) {
        return a == null || a.isBlank() ? b : a + ". " + b;
    }

    private static String cut(String text) {
        return text == null ? null : text.length() > 200 ? text.substring(0, 200) : text;
    }

    /** Otwarte partie wielu artykułów (dla kolektora). */
    @Transactional(readOnly = true)
    public List<ProductBatch> allOpen(UUID storeId) {
        return batches.findAllOpen(storeId);
    }

    @Transactional(readOnly = true)
    public List<ShelfDtos.BatchItem> rows(UUID storeId, Collection<UUID> ids) {
        return ids.isEmpty() ? List.of() : items(storeId, batches.findRows(storeId, ids));
    }
}
