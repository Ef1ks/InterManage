package com.intermanage.backend.ai.component;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.ai.entity.AiFeature;

/** Wybór modelu dla funkcji (data, ustawienia serwera, wyjątki) i koszt z cennika. */
class AiModelsTests {

    private static final LocalDate DECEMBER = LocalDate.of(2026, 12, 31);
    private static final LocalDate JANUARY = LocalDate.of(2027, 1, 1);

    @Test
    void strongFeaturesMoveToHydrogenInJanuary() {
        AiModels models = new AiModels("", "lite", "");
        assertThat(models.of(AiFeature.MEAT_SCAN, DECEMBER)).isEqualTo("gemini-3.8-flash");
        assertThat(models.of(AiFeature.MEAT_SCAN, JANUARY)).isEqualTo("gemini-4-hydrogen");
        assertThat(models.of(AiFeature.DATA_ENTRY_NAMES, JANUARY)).isEqualTo("lite");
        // Nazwy i marki od razu na Hydrogen i bez zapasu: mały model podaje je już przy podrodzinie.
        assertThat(models.of(AiFeature.DATA_ENTRY_BRANDS, DECEMBER)).isEqualTo("gemini-4-hydrogen");
        assertThat(models.fallback(AiFeature.DATA_ENTRY_BRANDS)).isEmpty();
        assertThat(models.fallback(AiFeature.MEAT_SCAN)).isEqualTo("lite");
        assertThat(models.of(AiFeature.DELIVERY_DOCUMENT_SCAN, JANUARY)).isEqualTo("lite");
    }

    @Test
    void serverSettingsWin() {
        AiModels models = new AiModels("mocny", "lite", "ASSISTANT=inny, DATA_ENTRY_NAMES=mocny");
        assertThat(models.of(AiFeature.MEAT_SCAN, JANUARY)).isEqualTo("mocny");
        assertThat(models.of(AiFeature.ASSISTANT, JANUARY)).isEqualTo("inny");
        assertThat(models.of(AiFeature.DATA_ENTRY_NAMES, JANUARY)).isEqualTo("mocny");
        assertThatThrownBy(() -> new AiModels("", "lite", "ASYSTENT=inny"))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new AiModels("", "lite", "ASSISTANT")).hasMessageContaining("GEMINI_FEATURE_MODELS");
    }

    @Test
    void costFollowsPriceOfTheDay() {
        // 1 mln wejścia, z tego 400 tys. z pamięci podręcznej, 100 tys. odpowiedzi z myśleniem
        assertThat(AiPrices.cost("gemini-3.8-flash", DECEMBER, 1_000_000, 400_000, 100_000))
                .isEqualByComparingTo("0.855");
        assertThat(AiPrices.cost("gemini-3.8-flash", JANUARY, 1_000_000, 400_000, 100_000))
                .isEqualByComparingTo("1.71");
        assertThat(AiPrices.cost("gemini-4-hydrogen", JANUARY, 1_000_000, 400_000, 100_000))
                .isEqualByComparingTo("1.68");
        assertThat(AiPrices.cost("nieznany", JANUARY, 1, 0, 1)).isNull();
    }
}
