package com.intermanage.backend.intake.service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.intake.dto.IntakeSettingsRequest;
import com.intermanage.backend.intake.dto.IntakeSettingsResponse;
import com.intermanage.backend.intake.dto.SupplierSettingRequest;
import com.intermanage.backend.intake.entity.IntakeStoreSettings;
import com.intermanage.backend.intake.entity.IntakeSupplierSettings;
import com.intermanage.backend.intake.mapper.DeliveryMapper;
import com.intermanage.backend.intake.repository.DeliveryRepository;
import com.intermanage.backend.intake.repository.IntakeStoreSettingsRepository;
import com.intermanage.backend.intake.repository.IntakeSupplierSettingsRepository;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/** Ustawienia automatu przyjęć: SLA, próg spadku ceny, automat bez akceptacji i jego trafność. */
@Service
public class IntakeSettingsService {

    private final IntakeStoreSettingsRepository storeSettings;
    private final IntakeSupplierSettingsRepository supplierSettings;
    private final DeliveryRepository deliveries;
    private final SupplierRepository suppliers;
    private final DeliveryMapper mapper;

    public IntakeSettingsService(IntakeStoreSettingsRepository storeSettings,
            IntakeSupplierSettingsRepository supplierSettings, DeliveryRepository deliveries,
            SupplierRepository suppliers, DeliveryMapper mapper) {
        this.storeSettings = storeSettings;
        this.supplierSettings = supplierSettings;
        this.deliveries = deliveries;
        this.suppliers = suppliers;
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
        return new IntakeSettingsResponse(store.getSlaHours(), store.getPriceDropPercent(), rows);
    }

    @Transactional
    public IntakeSettingsResponse saveStore(UUID storeId, IntakeSettingsRequest request, UUID userId) {
        IntakeStoreSettings store = storeSettings.findById(storeId).orElseGet(() -> new IntakeStoreSettings(storeId));
        store.update(request.slaHours(), request.priceDropPercent(), userId);
        storeSettings.save(store);
        return settings(storeId);
    }

    @Transactional
    public IntakeSettingsResponse saveSupplier(UUID storeId, UUID supplierId, SupplierSettingRequest request,
            UUID userId) {
        Supplier supplier = suppliers.findById(supplierId).filter(found -> storeId.equals(found.getStore().getId()))
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono dostawcy"));
        IntakeSupplierSettings setting = supplierSettings.findOfSupplier(storeId, supplierId)
                .orElseGet(() -> new IntakeSupplierSettings(storeId, supplier));
        boolean autoEntry = request.autoEntry() != null ? request.autoEntry() : setting.isAutoEntry();
        boolean invoiceDeliveries = request.invoiceDeliveries() != null ? request.invoiceDeliveries()
                : setting.isInvoiceDeliveries();
        if (invoiceDeliveries && !setting.isInvoiceDeliveries()
                && DeliveryInvoiceService.nip(supplier.getNip()) == null) {
            throw ApiException.badRequest("Dostawca nie ma NIP-u na liście dostawców, więc jego faktur nie da się "
                    + "rozpoznać. Uzupełnij NIP dostawcy");
        }
        setting.update(autoEntry, invoiceDeliveries, userId);
        supplierSettings.save(setting);
        return settings(storeId);
    }
}
