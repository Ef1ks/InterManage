package com.intermanage.backend.assistant.component;

import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.sales.repository.SaleRepository;

/**
 * Zapytania asystenta, które potrzebują własnej transakcji (ustawienia planisty {@code tuneForReport} działają do
 * końca transakcji). Osobny bean, bo pętla rozmowy z modelem trwa sekundy i nie może trzymać transakcji.
 */
@Component
public class AssistantQueries {

    private final SaleRepository sales;

    public AssistantQueries(SaleRepository sales) {
        this.sales = sales;
    }

    /** Sprzedaż w okresie każdego artykułu z podrodziną zaczynającą się od {@code prefix} (pusty = cały sklep). */
    @Transactional(readOnly = true)
    public List<SaleRepository.ArticleSales> articleSales(UUID storeId, LocalDate from, LocalDate to, String prefix) {
        sales.tuneForReport();
        return sales.sumGroupArticles(storeId, from, to, prefix);
    }
}
