package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIf;

import com.intermanage.backend.common.component.XlsxReader;
import com.intermanage.backend.dataentry.service.DataEntryLinkService;
import com.intermanage.backend.delirecipe.component.DeliRecipeParser;
import com.intermanage.backend.delirecipe.component.RecipeAnomalies;

/** Prawdziwy plik E-haccp ze sklepu. Pliku nie ma w repozytorium, więc test działa tylko tam, gdzie leży na dysku. */
class DeliRecipeRealFileTests {

    private static final Path FILE = Path.of("../E-haccp_3.2 Poznań Mrągowska 07.2026.xlsm");

    static boolean fileExists() {
        return Files.exists(FILE);
    }

    @Test
    @EnabledIf("fileExists")
    void readsAllFinishedProductsWithIngredients() throws Exception {
        DeliRecipeParser.Result result = new DeliRecipeParser(new XlsxReader()).parse(FILE);

        assertThat(result.recipes()).hasSize(115);
        assertThat(result.recipes().stream().mapToInt(recipe -> recipe.items().size()).sum()).isEqualTo(530);

        DeliRecipeParser.Recipe baleron = result.recipes().getFirst();
        assertThat(baleron.name()).isEqualTo("BALERON JEREMY");
        assertThat(baleron.sourceNumber()).isEqualTo(1);
        assertThat(baleron.chamberTemperature()).isEqualByComparingTo("85");
        assertThat(baleron.coreTemperature()).isEqualByComparingTo("71.2");
        assertThat(baleron.batchYield()).isEqualByComparingTo("100");
        assertThat(baleron.mercalysFactor()).isEqualByComparingTo("1");
        assertThat(baleron.trialDays()).isEqualTo(5);
        assertThat(baleron.items()).extracting(DeliRecipeParser.Item::name)
                .contains("MIĘSO WIEPRZOWE", "PROSPICE MAJERANEK", "PREMIUM R");
        assertThat(baleron.items().getFirst().quantity()).isEqualByComparingTo("100");
        assertThat(baleron.items().getFirst().unit()).isEqualTo("kg");

        // Do sprawdzenia: PEKLOSOL 220 kg w 59 wyrobach i przyprawa 62,6 kg w dwóch baleronach.
        long anomalies = result.recipes().stream().flatMap(recipe -> recipe.items().stream()
                .filter(item -> RecipeAnomalies.of(DataEntryLinkService.code(item.name()), item.quantity(),
                        item.unit(), recipe.batchYield()) != null))
                .count();
        assertThat(anomalies).isEqualTo(61);

        // Kolumny z liczbami bez nazwy wyrobu (za DP) i wiersze bez nazwy składnika są pomijane z ostrzeżeniem.
        assertThat(result.warnings()).hasSize(2);
    }
}
