package com.intermanage.backend.assistant.component;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.store.dto.StoreSummary;
import com.intermanage.backend.store.service.StoreService;

/**
 * Zapytania asystenta, które potrzebują własnej transakcji (ustawienia planisty {@code tuneForReport} działają do
 * końca transakcji). Osobny bean, bo pętla rozmowy z modelem trwa sekundy i nie może trzymać transakcji.
 */
@Component
public class AssistantQueries {

    private final SaleRepository sales;
    private final AppUserRepository users;
    private final StoreService stores;

    public AssistantQueries(SaleRepository sales, AppUserRepository users, StoreService stores) {
        this.sales = sales;
        this.users = users;
        this.stores = stores;
    }

    /** Inne aktywne sklepy, do których osoba ma dostęp. */
    @Transactional(readOnly = true)
    public List<StoreSummary> otherStores(UUID userId, UUID storeId) {
        return users.findById(userId).map(stores::accessibleStores).orElse(List.of()).stream()
                .filter(store -> !store.id().equals(storeId))
                .toList();
    }

    /** Sprzedaż w okresie każdego artykułu z podrodziną zaczynającą się od {@code prefix} (pusty = cały sklep). */
    @Transactional(readOnly = true)
    public List<SaleRepository.ArticleSales> articleSales(UUID storeId, LocalDate from, LocalDate to, String prefix) {
        sales.tuneForReport();
        return sales.sumGroupArticles(storeId, from, to, prefix);
    }
}
