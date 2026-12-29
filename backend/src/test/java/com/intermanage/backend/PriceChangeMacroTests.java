package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.promotion.component.PriceChangeMacro;

/** Zmiana cen z asystenta: cena zakupu na karcie (o ile pole nie jest zablokowane), taryfa, etykiety i kasy. */
class PriceChangeMacroTests {

    private static final LocalDate TODAY = LocalDate.of(2026, 12, 29);

    private static String macro(String price, String purchase) {
        return PriceChangeMacro.build(List.of(new PriceChangeMacro.Item("5905810004369", "0000099039514",
                "BUKIET SZAFIRKI", price == null ? null : new BigDecimal(price),
                purchase == null ? null : new BigDecimal(purchase), "2")), TODAY);
    }

    @Test
    void printsLabelsBeforeSendingPricesToTills() {
        List<String> lines = macro("1.99", null).lines().toList();
        assertThat(lines.get(lines.size() - 3)).startsWith("WEBLABELS|Mercalys|").contains("|PRINT|");
        assertThat(lines.get(lines.size() - 2)).startsWith("WEBTILLS|Mercalys|SEND|");
        assertThat(lines.getLast()).startsWith("WINMIN|");
        // Sama cena sprzedaży nie rusza karty i idzie na każdym RetiloDo.
        assertThat(macro("1.99", null)).doesNotContain("txmZ17_PABrut_TxtBox");
        assertThat(PriceChangeMacro.checksFields(macro("1.99", null))).isFalse();
    }

    @Test
    void changesPurchasePriceOnlyWhenFieldIsOpenAndThenSalePrice() {
        String macro = macro("24.9", "17.5");
        assertThat(macro).containsSubsequence(
                "WEBKEY|Mercalys|txtZ1_CodeITM_TxtBox|^a99039514{Enter}",
                "WEBIFENABLED|Mercalys|txmZ17_PABrut_TxtBox|zakup-blokada-99039514|",
                "WEBKEY|Mercalys|txmZ17_PABrut_TxtBox|^a17,50{Tab}",
                "WEBIFVALUE|Mercalys|txmZ21_PANet_TxtBox|",
                "WEBIFVALUE|Mercalys|txmZ25_PrixVente_TxtBox|^%CENASPRZEDAZY%$|",
                "WEBCLICK|Mercalys|btnB6_Valider_LnkBouton",
                "Ustawiono 99039514: cena zakupu 17,50",
                "LABEL|zakup-blokada-99039514",
                "Pominięto 99039514: ceny zakupu nie da się zmienić, pole na karcie jest zablokowane",
                "WEBCLICK|Mercalys|BanniereTarifVente_LnkAviso",
                "^a24,90{Tab}",
                "WEBLABELS|",
                "WEBTILLS|");
        assertThat(PriceChangeMacro.checksFields(macro)).isTrue();
    }

    @Test
    void purchasePriceAloneLeavesSalesTariff() {
        assertThat(macro(null, "17.50")).contains("txmZ17_PABrut_TxtBox|^a17,50{Tab}")
                .doesNotContain("BanniereTarifVente_LnkAviso");
    }

    /** Odtwarzacz szuka etykiety niżej: każdy przeskok musi mieć swoją po sobie. */
    @Test
    void everyJumpHasLabelBelow() {
        List<String> lines = macro("24.90", "17.50").lines().toList();
        for (int index = 0; index < lines.size(); index++) {
            String[] parts = lines.get(index).split("\\|");
            String label = switch (parts[0]) {
                case "WEBIFVALUE" -> parts[4];
                case "WEBIFSEEN", "WEBIFENABLED" -> parts[3];
                default -> null;
            };
            if (label != null) {
                Set<String> below = lines.subList(index + 1, lines.size()).stream()
                        .filter(line -> line.startsWith("LABEL|")).map(line -> line.substring(6))
                        .collect(Collectors.toSet());
                assertThat(below).as(lines.get(index)).contains(label);
            }
        }
    }

    @Test
    void readsWhatMacroSkipped() {
        assertThat(PriceChangeMacro.skipped("""
                Pominięto 99039514: ceny zakupu nie da się zmienić, pole na karcie jest zablokowane\r
                Ustawiono 99023342: cena zakupu 5,10\r
                Wydruki: 1"""))
                .containsOnlyKeys("99039514")
                .containsValue("ceny zakupu nie da się zmienić, pole na karcie jest zablokowane");
        assertThat(PriceChangeMacro.skipped(null)).isEmpty();
    }
}
