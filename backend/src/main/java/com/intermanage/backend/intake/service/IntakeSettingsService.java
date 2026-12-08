package com.intermanage.backend.intake.service;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.dto.PriceControlRequest;
import com.intermanage.backend.dataentry.entity.DataEntryPriceControlFile;
import com.intermanage.backend.dataentry.service.DataEntryPriceControlService;
import com.intermanage.backend.intake.dto.FreshPriceDecisionRequest;
import com.intermanage.backend.intake.dto.FreshPriceResponse;
import com.intermanage.backend.intake.dto.IntakeSettingsRequest;
import com.intermanage.backend.intake.dto.IntakeSettingsResponse;
import com.intermanage.backend.intake.dto.SupplierSettingRequest;
import com.intermanage.backend.intake.entity.FreshPriceStatus;
import com.intermanage.backend.intake.entity.IntakeFreshPrice;
import com.intermanage.backend.intake.entity.IntakeStoreSettings;
import com.intermanage.backend.intake.entity.IntakeSupplierSettings;
import com.intermanage.backend.intake.mapper.DeliveryMapper;
import com.intermanage.backend.intake.repository.DeliveryRepository;
import com.intermanage.backend.intake.repository.IntakeFreshPriceRepository;
import com.intermanage.backend.intake.repository.IntakeStoreSettingsRepository;
import com.intermanage.backend.intake.repository.IntakeSupplierSettingsRepository;
import com.intermanage.backend.store.component.DefaultFolders;
import com.intermanage.backend.store.service.StoreFileQueueService;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Ustawienia automatu przyjęć (SLA, próg spadku ceny, warzywa i mięso, automat bez akceptacji, trafność) i strona
 * „Przyjęcia warzyw i mięsa”: pracownik działu ustala ceny artykułów z wprowadzonych dostaw.
 */
@Service
public class IntakeSettingsService {

    /** Rozstrzygnięte pozycje warzyw i mięsa widać jeszcze tyle dni. */
    private static final Duration FRESH_HISTORY = Duration.ofDays(14);

    private final IntakeStoreSettingsRepository storeSettings;
    private final IntakeSupplierSettingsRepository supplierSettings;
    private final IntakeFreshPriceRepository freshPrices;
    private final DeliveryRepository deliveries;
    private final SupplierRepository suppliers;
    private final AppUserRepository users;
    private final DataEntryPriceControlService priceControl;
    private final StoreFileQueueService fileQueue;
    private final DeliveryMapper mapper;

    public IntakeSettingsService(IntakeStoreSettingsRepository storeSettings,
            IntakeSupplierSettingsRepository supplierSettings, IntakeFreshPriceRepository freshPrices,
            DeliveryRepository deliveries, SupplierRepository suppliers, AppUserRepository users,
            DataEntryPriceControlService priceControl, StoreFileQueueService fileQueue, DeliveryMapper mapper) {
        this.storeSettings = storeSettings;
        this.supplierSettings = supplierSettings;
        this.freshPrices = freshPrices;
        this.deliveries = deliveries;
        this.suppliers = suppliers;
        this.users = users;
        this.priceControl = priceControl;
        this.fileQueue = fileQueue;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public IntakeSettingsResponse settings(UUID storeId) {
        IntakeStoreSettings store = storeSettings.findById(storeId).orElseGet(() -> new IntakeStoreSettings(storeId));
        Map<UUID, DeliveryRepository.SupplierAccuracy> accuracy = deliveries.accuracy(storeId).stream()
                .collect(Collectors.toMap(DeliveryRepository.SupplierAccuracy::getSupplierId, Function.identity()));
        List<IntakeSettingsResponse.SupplierSetting> rows = new ArrayList<>();
        Set<UUID> listed = new HashSet<>();
        for (IntakeSupplierSettings setting : supplierSettings.findInStore(storeId)) {
            DeliveryRepository.SupplierAccuracy stats = accuracy.get(setting.getSupplier().getId());
            rows.add(mapper.toSupplierSetting(setting, stats == null ? 0 : stats.getEntered(),
                    stats == null ? 0 : stats.getWithoutEdits()));
            listed.add(setting.getSupplier().getId());
        }
        List<UUID> rest = accuracy.keySet().stream().filter(id -> !listed.contains(id)).toList();
        for (Supplier supplier : suppliers.findAllById(rest)) {
            DeliveryRepository.SupplierAccuracy stats = accuracy.get(supplier.getId());
            rows.add(mapper.toSupplierSetting(supplier, stats.getEntered(), stats.getWithoutEdits()));
        }
        rows.sort(Comparator.comparing(row -> row.supplierName() == null ? "" : row.supplierName(),
                String.CASE_INSENSITIVE_ORDER));
        List<IntakeSettingsResponse.Person> people = users.findActiveWithStoreAccess(storeId).stream()
                .sorted(Comparator.comparing(AppUser::getDisplayName, String.CASE_INSENSITIVE_ORDER))
                .map(mapper::toPerson).toList();
        return new IntakeSettingsResponse(store.getSlaHours(), store.getPriceDropPercent(),
                store.getFreshMarginAlert(), rows, people);
    }

    @Transactional
    public IntakeSettingsResponse saveStore(UUID storeId, IntakeSettingsRequest request, UUID userId) {
        IntakeStoreSettings store = storeSettings.findById(storeId).orElseGet(() -> new IntakeStoreSettings(storeId));
        store.update(request.slaHours(), request.priceDropPercent(), request.freshMarginAlert(), userId);
        storeSettings.save(store);
        return settings(storeId);
    }

    @Transactional
    public IntakeSettingsResponse saveSupplier(UUID storeId, UUID supplierId, SupplierSettingRequest request,
            UUID userId) {
        Supplier supplier = suppliers.findById(supplierId).filter(found -> storeId.equals(found.getStore().getId()))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dostawcy"));
        AppUser assignee = null;
        if (request.assigneeId() != null) {
            assignee = users.findActiveWithStoreAccess(storeId).stream()
                    .filter(user -> user.getId().equals(request.assigneeId())).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("Ta osoba nie ma dostępu do sklepu"));
        }
        IntakeSupplierSettings setting = supplierSettings.findOfSupplier(storeId, supplierId)
                .orElseGet(() -> new IntakeSupplierSettings(storeId, supplier));
        setting.update(Boolean.TRUE.equals(request.fresh()), assignee, request.marginAlert(),
                Boolean.TRUE.equals(request.autoEntry()), userId);
        supplierSettings.save(setting);
        return settings(storeId);
    }

    // ---------- warzywa i mięso

    @Transactional(readOnly = true)
    public List<FreshPriceResponse> freshPrices(UUID storeId, AppUserPrincipal principal) {
        List<IntakeFreshPrice> found = freshPrices.findRecent(storeId, Instant.now().minus(FRESH_HISTORY));
        Map<UUID, IntakeSupplierSettings> settings = settingsBySupplier(storeId);
        BigDecimal storeAlert = storeSettings.findById(storeId).map(IntakeStoreSettings::getFreshMarginAlert)
                .orElse(IntakeStoreSettings.DEFAULT_FRESH_MARGIN);
        boolean editor = principal.has("DELIVERY_INTAKE:EDIT");
        return found.stream().map(price -> {
            IntakeSupplierSettings setting = price.getDelivery().getSupplier() == null ? null
                    : settings.get(price.getDelivery().getSupplier().getId());
            BigDecimal alert = setting != null && setting.getMarginAlert() != null ? setting.getMarginAlert()
                    : storeAlert;
            boolean below = price.getMarginBefore() == null || price.getMarginBefore().compareTo(alert) < 0;
            AppUser assignee = setting == null ? null : setting.getAssignee();
            boolean canDecide = editor || (assignee != null && assignee.getId().equals(principal.getId()));
            return mapper.toFreshPrice(price, alert, below, assignee == null ? null : assignee.getDisplayName(),
                    canDecide);
        }).toList();
    }

    /**
     * Decyzje pracownika działu: nowe ceny idą jednym plikiem CTRLPRIX na dostawcę (z niego cenówki), a „zostaje”
     * zamyka pozycję. Rozstrzyga przypisany pracownik albo osoba z EDIT.
     */
    @Transactional
    public List<FreshPriceResponse> decide(UUID storeId, FreshPriceDecisionRequest request,
            AppUserPrincipal principal) {
        Map<UUID, FreshPriceDecisionRequest.Item> items = request.items().stream()
                .collect(Collectors.toMap(FreshPriceDecisionRequest.Item::id, Function.identity(), (a, b) -> b));
        List<IntakeFreshPrice> found = freshPrices.findInStore(storeId, items.keySet());
        Map<UUID, IntakeSupplierSettings> settings = settingsBySupplier(storeId);
        boolean editor = principal.has("DELIVERY_INTAKE:EDIT");
        AppUser user = users.getReferenceById(principal.getId());
        Map<UUID, List<IntakeFreshPrice>> changedBySupplier = new HashMap<>();
        for (IntakeFreshPrice price : found) {
            if (price.getStatus() != FreshPriceStatus.OPEN) {
                continue;
            }
            Supplier supplier = price.getDelivery().getSupplier();
            IntakeSupplierSettings setting = supplier == null ? null : settings.get(supplier.getId());
            boolean assigned = setting != null && setting.getAssignee() != null
                    && setting.getAssignee().getId().equals(principal.getId());
            if (!editor && !assigned) {
                throw ApiException.forbidden("Ceny tego dostawcy ustala przypisany pracownik");
            }
            BigDecimal salePrice = items.get(price.getId()).salePrice();
            if (salePrice == null) {
                price.kept(user);
            } else {
                price.changed(salePrice, user);
                changedBySupplier.computeIfAbsent(supplier == null ? null : supplier.getId(), key -> new ArrayList<>())
                        .add(price);
            }
        }
        for (Map.Entry<UUID, List<IntakeFreshPrice>> entry : changedBySupplier.entrySet()) {
            List<PriceControlRequest.Row> rows = entry.getValue().stream()
                    .filter(price -> price.getProduct().getEan() != null)
                    .map(price -> new PriceControlRequest.Row(price.getProduct().getEan(), price.getNewSalePrice()))
                    .toList();
            if (rows.isEmpty()) {
                continue;
            }
            DataEntryPriceControlFile file = priceControl.generate(storeId,
                    new PriceControlRequest(entry.getKey(), null, null, rows), principal.getId(),
                    principal.getUsername());
            fileQueue.add(storeId, DefaultFolders.PROTO, "Protokoły, zmiany cen, etykiety i zamówienia",
                    "warzywa-mieso", "Ceny warzyw i mięsa", file.getFileName(), file.getContent(), principal.getId());
        }
        return freshPrices(storeId, principal);
    }

    /** Cofnięcie „cena zostaje” (nowej ceny wysłanej do programu sklepu nie cofa). */
    @Transactional
    public List<FreshPriceResponse> reopen(UUID storeId, UUID id, AppUserPrincipal principal) {
        IntakeFreshPrice price = freshPrices.findInStore(storeId, List.of(id)).stream().findFirst()
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono pozycji"));
        if (price.getStatus() == FreshPriceStatus.CHANGED) {
            throw ApiException.conflict("Nowa cena już poszła do programu sklepu. Zmień ją jeszcze raz");
        }
        price.reopen();
        return freshPrices(storeId, principal);
    }

    private Map<UUID, IntakeSupplierSettings> settingsBySupplier(UUID storeId) {
        return supplierSettings.findInStore(storeId).stream()
                .collect(Collectors.toMap(setting -> setting.getSupplier().getId(), Function.identity()));
    }
}
