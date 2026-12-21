package com.intermanage.backend.bakery.service;

import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.bakery.dto.BakeryReturnSettings;
import com.intermanage.backend.bakery.entity.BakeryReturnRule;
import com.intermanage.backend.bakery.entity.BakeryReturnSettlement;
import com.intermanage.backend.bakery.entity.BakeryWz;
import com.intermanage.backend.bakery.repository.BakeryReturnRuleRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Jak dostawca piekarni rozlicza zwroty dopisane na WZ, osobno dla każdego dnia tygodnia. Domyślnie korektą faktury;
 * dostawca, który odlicza zwrot na samym WZ albo na fakturze (Sofian, sobota na następnej), ma to ustawione, a wtedy
 * podsumowanie odlicza zwrot od zakupu z WZ zamiast czekać na korektę.
 */
@Service
public class BakeryReturnRuleService {

    private final BakeryReturnRuleRepository rules;
    private final SupplierRepository suppliers;
    private final AppUserRepository users;

    public BakeryReturnRuleService(BakeryReturnRuleRepository rules, SupplierRepository suppliers,
            AppUserRepository users) {
        this.rules = rules;
        this.suppliers = suppliers;
        this.users = users;
    }

    /** Ustawienie dostawcy, bez wiersza domyślne (każdy dzień korektą). */
    @Transactional(readOnly = true)
    public BakeryReturnSettings of(UUID supplierId) {
        return rules.findById(supplierId).map(rule -> new BakeryReturnSettings(rule.getDays()))
                .orElse(BakeryReturnSettings.DEFAULT);
    }

    @Transactional(readOnly = true)
    public BakeryReturnSettings get(UUID storeId, UUID supplierId) {
        requireSupplier(storeId, supplierId);
        return of(supplierId);
    }

    @Transactional
    public BakeryReturnSettings update(UUID storeId, UUID supplierId, BakeryReturnSettings settings, UUID userId) {
        requireSupplier(storeId, supplierId);
        BakeryReturnRule rule = rules.findById(supplierId).orElseGet(() -> new BakeryReturnRule(supplierId));
        rule.set(settings.days(), users.getReferenceById(userId));
        rules.save(rule);
        return of(supplierId);
    }

    /** Jak rozliczono zwrot z tego WZ: wyjątek ustawiony przy WZ, inaczej dzień tygodnia jego daty. */
    public static BakeryReturnSettlement settlement(BakeryReturnSettings settings, BakeryWz wz) {
        return settings.of(wz.getReturnSettlement(), wz.getDeliveryDate());
    }

    private void requireSupplier(UUID storeId, UUID supplierId) {
        suppliers.findInStore(storeId, supplierId)
                .orElseThrow(() -> ApiException.badRequest("Wybierz dostawcę z listy dostawców sklepu"));
    }
}
