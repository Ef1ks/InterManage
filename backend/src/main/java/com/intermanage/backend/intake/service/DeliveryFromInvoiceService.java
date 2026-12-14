package com.intermanage.backend.intake.service;

import java.time.LocalDate;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.DeliveryKind;
import com.intermanage.backend.intake.entity.IntakeSupplierSettings;
import com.intermanage.backend.intake.repository.DeliveryRepository;
import com.intermanage.backend.intake.repository.IntakeSupplierSettingsRepository;
import com.intermanage.backend.ksef.component.DeliveryAddress;
import com.intermanage.backend.ksef.entity.KsefInvoice;
import com.intermanage.backend.ksef.repository.KsefConnectionRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Dostawy z samych faktur: dostawca „z faktur” (piekarnia przywozi towar codziennie na WZ, a fakturę za całość
 * wystawia do KSeF później) nie jest zgłaszany z telefonu. Jego wolna, niewprowadzona faktura widoczna w sklepie sama
 * tworzy dostawę „do potwierdzenia” z przypiętą fakturą; po potwierdzeniu idzie jak każda inna („Wprowadź”), a artykuły
 * zostają w obecnej cenie i czekają w Kontroli cen zakupów świeżych.
 */
@Service
public class DeliveryFromInvoiceService {

    /** Faktury wystawione najwyżej tyle dni przed włączeniem dostawcy (ostatnia faktura zbiorcza też wchodzi). */
    static final int DAYS_BEFORE_ENABLED = 7;

    private final IntakeSupplierSettingsRepository settings;
    private final DeliveryRepository deliveries;
    private final DeliveryInvoiceService invoices;
    private final DeliveryProgressService progress;
    private final KsefConnectionRepository connections;
    private final StoreRepository stores;
    private final AppUserRepository users;

    public DeliveryFromInvoiceService(IntakeSupplierSettingsRepository settings, DeliveryRepository deliveries,
            DeliveryInvoiceService invoices, DeliveryProgressService progress, KsefConnectionRepository connections,
            StoreRepository stores, AppUserRepository users) {
        this.settings = settings;
        this.deliveries = deliveries;
        this.invoices = invoices;
        this.progress = progress;
        this.connections = connections;
        this.stores = stores;
        this.users = users;
    }

    /** Nowe dostawy z faktur wszystkich dostawców „z faktur” w sklepach z trybem testowym; zwraca ich liczbę. */
    @Transactional
    public int createAll() {
        int created = 0;
        Map<UUID, Store> storeById = new HashMap<>();
        for (IntakeSupplierSettings setting : settings.findInvoiceDeliveries()) {
            Store store = storeById.computeIfAbsent(setting.getStoreId(), id -> stores.findById(id).orElse(null));
            if (store == null || !store.isTestMode() || setting.getUpdatedBy() == null) {
                continue;
            }
            created += create(store, setting);
        }
        return created;
    }

    private int create(Store store, IntakeSupplierSettings setting) {
        UUID storeId = store.getId();
        String companyNip = invoices.companyNip(storeId);
        String sellerNip = DeliveryInvoiceService.nip(setting.getSupplier().getNip());
        if (companyNip == null || sellerNip == null) {
            return 0;
        }
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        LocalDate from = today.minusDays(DeliveryInvoiceService.LOOKBACK.toDays());
        if (setting.getInvoiceDeliveriesSince() != null) {
            LocalDate enabled = setting.getInvoiceDeliveriesSince().atZone(StoreTime.ZONE).toLocalDate()
                    .minusDays(DAYS_BEFORE_ENABLED);
            from = enabled.isAfter(from) ? enabled : from;
        }
        List<KsefInvoice> found = invoices.ofSeller(storeId, companyNip, sellerNip, from, today.plusDays(1)).stream()
                .filter(invoice -> !invoice.isCorrection()).toList();
        if (found.isEmpty()) {
            return 0;
        }
        Set<UUID> taken = new HashSet<>(invoices.taken(found));
        taken.addAll(deliveries.findInvoiceKindInvoices(storeId, found.stream().map(KsefInvoice::getId).toList()));
        Set<UUID> entered = progress.entered(storeId, found.stream().map(KsefInvoice::getId).toList());
        Map<UUID, String> addressKeys = addressKeys(companyNip);
        int created = 0;
        for (KsefInvoice invoice : found) {
            if (taken.contains(invoice.getId()) || entered.contains(invoice.getId())
                    || !belongsHere(storeId, invoice, addressKeys)) {
                continue;
            }
            Delivery delivery = new Delivery(UUID.randomUUID(), storeId, DeliveryKind.INVOICE,
                    users.getReferenceById(setting.getUpdatedBy()));
            delivery.supplier(setting.getSupplier(), null, null, false);
            delivery.document(invoice.getInvoiceNumber(), invoice.getIssueDate());
            delivery.invoice(invoice.getId(), null);
            deliveries.save(delivery);
            created++;
        }
        return created;
    }

    /** Ulica z numerem każdego sklepu firmy (do faktur bez IDWew, patrz {@link #belongsHere}). */
    private Map<UUID, String> addressKeys(String companyNip) {
        Map<UUID, String> keys = new HashMap<>();
        for (Store store : stores.findAllById(connections.findStoreIdsByNip(companyNip))) {
            String key = DeliveryAddress.storeKey(store.getAddress());
            if (key != null) {
                keys.put(store.getId(), key);
            }
        }
        return keys;
    }

    /**
     * Faktura bez IDWew jest widoczna we wszystkich sklepach firmy. Gdy adres dostawy na niej wskazuje inny sklep
     * firmy (a nie ten), dostawa tam nie powstaje; bez adresu albo z nieznanym powstaje w pierwszym sklepie, który ją
     * weźmie (faktura należy do jednej dostawy).
     */
    static boolean belongsHere(UUID storeId, KsefInvoice invoice, Map<UUID, String> addressKeys) {
        String address = invoice.getDeliveryAddress();
        if (!invoice.getInternalIds().isEmpty() || address == null) {
            return true;
        }
        if (DeliveryAddress.matches(address, addressKeys.get(storeId))) {
            return true;
        }
        return addressKeys.entrySet().stream().noneMatch(entry -> !entry.getKey().equals(storeId)
                && DeliveryAddress.matches(address, entry.getValue()));
    }
}
