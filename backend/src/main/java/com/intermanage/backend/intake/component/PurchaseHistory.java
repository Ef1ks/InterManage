package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.intake.dto.EntryProposal;

/**
 * Ceny zakupu artykułów z ostatnich przyjęć PZ (raport dokumentów sklepu), do porównania z ceną z faktury w podglądzie
 * przyjęcia. Cena zakupu w kartotece bywa nieaktualna albo z dostawy innego dostawcy, a pojedyncza dostawa bywa w cenie
 * promocyjnej zakupu, więc odniesieniem jest kilka ostatnich przyjęć ({@link #reference}).
 */
@Component
public class PurchaseHistory {

    /** Ile ostatnich przyjęć artykułu bierzemy pod uwagę. */
    public static final int COUNT = 3;

    /** Z jakiego okresu (miesiące wstecz). */
    private static final int MONTHS = 6;

    private final DocumentLineRepository lines;

    public PurchaseHistory(DocumentLineRepository lines) {
        this.lines = lines;
    }

    /** Do {@link #COUNT} ostatnich przyjęć każdego z artykułów, od najnowszego; artykułu bez przyjęć nie ma w wyniku. */
    public Map<String, List<EntryProposal.RecentPurchase>> recent(UUID storeId, Collection<String> itm8s) {
        Map<String, List<EntryProposal.RecentPurchase>> result = new HashMap<>();
        if (itm8s.isEmpty()) {
            return result;
        }
        LocalDateTime since = LocalDateTime.now(StoreTime.ZONE).minusMonths(MONTHS);
        for (DocumentLineRepository.LastDeliveryPrice row : lines.findRecentDeliveryPrices(storeId, since, itm8s,
                COUNT)) {
            if (row.getPrice() == null || row.getPrice().signum() <= 0) {
                continue;
            }
            result.computeIfAbsent(row.getItm8(), key -> new ArrayList<>()).add(new EntryProposal.RecentPurchase(
                    row.getDocumentDate() == null ? null : row.getDocumentDate().toLocalDate(),
                    row.getSupplierName(), row.getPrice()));
        }
        return result;
    }

    /**
     * Cena odniesienia z ostatnich przyjęć: jedna = ta, z dwóch wyższa, z trzech środkowa. Dostawa w cenie promocyjnej
     * zakupu jest tańsza od pozostałych, więc nie zaniża odniesienia; {@code null} bez przyjęć.
     */
    public static BigDecimal reference(List<EntryProposal.RecentPurchase> recent) {
        if (recent == null || recent.isEmpty()) {
            return null;
        }
        List<BigDecimal> prices = recent.stream().map(EntryProposal.RecentPurchase::price).sorted().toList();
        return prices.size() <= 2 ? prices.getLast() : prices.get(prices.size() / 2);
    }
}
