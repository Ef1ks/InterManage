package com.intermanage.backend.intake.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.intake.dto.DeliveryResponse;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.DeliveryStatus;
import com.intermanage.backend.intake.entity.DiscrepancyResolution;
import com.intermanage.backend.intake.entity.EntryState;
import com.intermanage.backend.intake.entity.IntakeSupplierSettings;
import com.intermanage.backend.intake.mapper.DeliveryMapper;
import com.intermanage.backend.intake.repository.IntakeSupplierSettingsRepository;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.ksef.entity.KsefInvoiceEntry;
import com.intermanage.backend.ksef.repository.KsefInvoiceEntryRepository;
import com.intermanage.backend.ksef.repository.KsefInvoiceRepository;

/** Droga dostawy do wprowadzenia ({@link DeliveryResponse.Progress}): faktura, korekta, stan wprowadzania. */
@Service
public class DeliveryProgressService {

    public static final String READY = "READY";
    /** Zapisana w programie sklepu, czeka na godzinne makro zamknięć. */
    public static final String CLOSE_QUEUED = "CLOSE_QUEUED";

    private final KsefInvoiceRepository invoices;
    private final KsefInvoiceEntryRepository entries;
    private final IntakeSupplierSettingsRepository supplierSettings;
    private final DeliveryMapper mapper;

    public DeliveryProgressService(KsefInvoiceRepository invoices, KsefInvoiceEntryRepository entries,
            IntakeSupplierSettingsRepository supplierSettings, DeliveryMapper mapper) {
        this.invoices = invoices;
        this.entries = entries;
        this.supplierSettings = supplierSettings;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public Map<UUID, DeliveryResponse.Progress> progress(UUID storeId, Collection<Delivery> deliveries) {
        if (deliveries.isEmpty()) {
            return Map.of();
        }
        Set<UUID> invoiceIds = deliveries.stream()
                .flatMap(delivery -> Stream.of(delivery.getKsefInvoiceId(), delivery.getCorrectionInvoiceId()))
                .filter(Objects::nonNull).collect(Collectors.toSet());
        Map<UUID, KsefInvoice> byId = invoiceIds.isEmpty() ? Map.of()
                : invoices.findAllById(invoiceIds).stream()
                        .collect(Collectors.toMap(KsefInvoice::getId, Function.identity()));
        Set<UUID> entered = entered(storeId, invoiceIds);
        Map<UUID, IntakeSupplierSettings> settings = supplierSettings.findInStore(storeId).stream()
                .collect(Collectors.toMap(setting -> setting.getSupplier().getId(), Function.identity()));
        Map<UUID, DeliveryResponse.Progress> result = new HashMap<>();
        for (Delivery delivery : deliveries) {
            KsefInvoice invoice = delivery.getKsefInvoiceId() == null ? null : byId.get(delivery.getKsefInvoiceId());
            KsefInvoice correction = delivery.getCorrectionInvoiceId() == null ? null
                    : byId.get(delivery.getCorrectionInvoiceId());
            IntakeSupplierSettings setting = delivery.getSupplier() == null ? null
                    : settings.get(delivery.getSupplier().getId());
            result.put(delivery.getId(), mapper.toProgress(delivery,
                    stage(delivery, invoice != null && entered.contains(invoice.getId())),
                    invoice == null ? null : mapper.toInvoice(invoice),
                    correction == null ? null : mapper.toInvoice(correction),
                    setting != null && setting.isFresh(), setting != null && setting.isAutoEntry()));
        }
        return result;
    }

    /** Etap jednej dostawy ({@code invoiceEntered}: jej faktura jest już oznaczona jako wprowadzona w sklepie). */
    public static String stage(Delivery delivery, boolean invoiceEntered) {
        if (delivery.isCancelled()) {
            return "CANCELLED";
        }
        if (delivery.getStatus() == DeliveryStatus.NEW) {
            return "NEW";
        }
        if (delivery.getEntryState() == EntryState.SAVING && delivery.getCloseQueuedAt() != null) {
            return CLOSE_QUEUED;
        }
        if (delivery.getEntryState() != null) {
            return delivery.getEntryState().name();
        }
        if (delivery.getKsefInvoiceId() == null) {
            return "WAITING_INVOICE";
        }
        if (needsCorrection(delivery) && delivery.getCorrectionInvoiceId() == null) {
            return "WAITING_CORRECTION";
        }
        return invoiceEntered ? "ALREADY_ENTERED" : READY;
    }

    public static boolean needsCorrection(Delivery delivery) {
        return !delivery.isQuantitiesMatch()
                && delivery.getDiscrepancyResolution() == DiscrepancyResolution.CORRECTION;
    }

    /** Faktury z {@code invoiceIds} oznaczone w sklepie jako wprowadzone (przyjęcie PZ albo ręcznie). */
    public Set<UUID> entered(UUID storeId, Collection<UUID> invoiceIds) {
        if (invoiceIds.isEmpty()) {
            return Set.of();
        }
        List<KsefInvoiceEntry.Key> keys = invoiceIds.stream().map(id -> new KsefInvoiceEntry.Key(storeId, id))
                .toList();
        Set<UUID> result = new HashSet<>();
        entries.findAllById(keys).forEach(entry -> result.add(entry.getId().invoiceId()));
        return result;
    }
}
