package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.intake.component.PurchaseHistory;
import com.intermanage.backend.intake.dto.EntryProposal;

/** Cena odniesienia z ostatnich przyjęć: jedna dostawa w cenie promocyjnej zakupu jej nie zaniża. */
class PurchaseHistoryTests {

    private static List<EntryProposal.RecentPurchase> prices(String... values) {
        return Arrays.stream(values)
                .map(value -> new EntryProposal.RecentPurchase(LocalDate.of(2026, 12, 1), "DOSTAWCA",
                        new BigDecimal(value)))
                .toList();
    }

    @Test
    void noDeliveriesGiveNoReference() {
        assertThat(PurchaseHistory.reference(List.of())).isNull();
        assertThat(PurchaseHistory.reference(null)).isNull();
    }

    @Test
    void oneDeliveryIsTheReference() {
        assertThat(PurchaseHistory.reference(prices("2.40"))).isEqualByComparingTo("2.40");
    }

    @Test
    void ofTwoDeliveriesTheHigherOne() {
        assertThat(PurchaseHistory.reference(prices("1.20", "2.40"))).isEqualByComparingTo("2.40");
    }

    @Test
    void ofThreeDeliveriesTheMiddleOne() {
        assertThat(PurchaseHistory.reference(prices("1.20", "2.38", "2.45"))).isEqualByComparingTo("2.38");
        assertThat(PurchaseHistory.reference(prices("2.45", "4.70", "2.38"))).isEqualByComparingTo("2.45");
    }
}
