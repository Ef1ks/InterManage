package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.shelf.component.ExpiryScoring;
import com.intermanage.backend.shelf.component.ExpiryScoring.Risk;
import com.intermanage.backend.shelf.entity.BatchStatus;

/** Wskaźnik, okno alertu, reguły dni i strażnik kolejności dat bez bazy. */
class ExpiryScoringTests {

    private static final LocalDate TODAY = LocalDate.of(2026, 11, 27);

    @Test
    void scoreSplitsIntoRisks() {
        // 9 sprzedanych z 10 + 0 starych: niemal na pewno leży.
        assertThat(ExpiryScoring.risk(ExpiryScoring.score(bd(9), bd(10), null))).isEqualTo(Risk.HIGH_RISK);
        // Granice: 1,0 i 2,5 to jeszcze „do sprawdzenia”.
        assertThat(ExpiryScoring.risk(ExpiryScoring.score(bd(10), bd(10), null))).isEqualTo(Risk.MEDIUM_RISK);
        assertThat(ExpiryScoring.risk(ExpiryScoring.score(bd(25), bd(8), bd(2)))).isEqualTo(Risk.MEDIUM_RISK);
        assertThat(ExpiryScoring.risk(ExpiryScoring.score(bd(26), bd(8), bd(2)))).isEqualTo(Risk.LIKELY_SOLD);
        // Stare sztuki z pytania przy wykładaniu podnoszą mianownik.
        assertThat(ExpiryScoring.score(bd(12), bd(4), bd(4))).isEqualByComparingTo("1.5");
        // Bez ilości nie ma czego sprzedać.
        assertThat(ExpiryScoring.score(bd(3), BigDecimal.ZERO, null)).isNull();
        assertThat(ExpiryScoring.risk(null)).isEqualTo(Risk.LIKELY_SOLD);
    }

    @Test
    void discountSilencesAlertUntilExpiryDay() {
        assertThat(ExpiryScoring.inAlert(BatchStatus.ACTIVE, TODAY.plusDays(3), 3, TODAY)).isTrue();
        assertThat(ExpiryScoring.inAlert(BatchStatus.ACTIVE, TODAY.plusDays(4), 3, TODAY)).isFalse();
        assertThat(ExpiryScoring.inAlert(BatchStatus.DISCOUNTED, TODAY.plusDays(1), 3, TODAY)).isFalse();
        assertThat(ExpiryScoring.inAlert(BatchStatus.DISCOUNTED, TODAY, 3, TODAY)).isTrue();
        assertThat(ExpiryScoring.inAlert(BatchStatus.DEPLETED, TODAY, 3, TODAY)).isFalse();
    }

    @Test
    void mostSpecificRuleWins() {
        Map<String, ExpiryScoring.Rule> byCode = Map.of("01", new ExpiryScoring.Rule(4, false),
                "0101", new ExpiryScoring.Rule(2, true));
        Map<String, ExpiryScoring.Rule> byItm8 = Map.of("7", new ExpiryScoring.Rule(1, false));
        assertThat(ExpiryScoring.rule("5", "010101", Map.of(), byCode, 14)).isEqualTo(new ExpiryScoring.Rule(2, true));
        assertThat(ExpiryScoring.rule("5", "010201", Map.of(), byCode, 14).alertDays()).isEqualTo(4);
        assertThat(ExpiryScoring.rule("7", "010101", byItm8, byCode, 14).alertDays()).isEqualTo(1);
        assertThat(ExpiryScoring.rule("5", "500101", byItm8, byCode, 14)).isEqualTo(new ExpiryScoring.Rule(14, false));
        assertThat(ExpiryScoring.rule("5", null, byItm8, byCode, 14).alertDays()).isEqualTo(14);
    }

    @Test
    void reverseDateGuard() {
        assertThat(ExpiryScoring.shorterThanShelf(TODAY.plusDays(3), TODAY.plusDays(5))).isTrue();
        assertThat(ExpiryScoring.shorterThanShelf(TODAY.plusDays(5), TODAY.plusDays(5))).isFalse();
        assertThat(ExpiryScoring.shorterThanShelf(TODAY.plusDays(3), null)).isFalse();
    }

    private static BigDecimal bd(int value) {
        return BigDecimal.valueOf(value);
    }
}
