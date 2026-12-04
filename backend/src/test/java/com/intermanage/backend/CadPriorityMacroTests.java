package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.cadtop.component.CadPriorityMacro;
import com.intermanage.backend.cadtop.component.CadPriorityMacro.Item;

/** Makro ITM8 z cadencier: kroki ze skanu ekranów Mercalys, przeskoki i odczyt wyniku. */
class CadPriorityMacroTests {

    private final String macro = CadPriorityMacro.build(List.of(
            new Item("5900983005014", "0000000000604", "0000061509966"),
            new Item("2485390000000", "0000099000800", "0000000000800")));

    @Test
    void setsPriorityAndActivityOnCard() {
        assertThat(macro).startsWith("# ITM8 z cadencier, priorytet i aktywność: 2\r\nWINOPEN|Mercalys ahk_exe Mercalys.exe\r\n")
                .endsWith("WINMIN|Mercalys ahk_exe Mercalys.exe\r\n");
        assertThat(List.of(macro.split("\r\n"))).containsSubsequence(
                "WEBKEY|Mercalys|txtZ1_CodeITM_TxtBox|^a604{Enter}",
                "WEBIFVALUE|Mercalys|txtZ4_CodeEAN_TxtBox|^0*5900983005014$|inny-ean-604|3000",
                "WEBCLICK|Mercalys|lnkZ1_CodeITM_LnkAviso",
                "WEBKEY|Mercalys|txtZ02_Itm_TxtBox|^a61509966{Tab}",
                "WEBIFVALUE|Mercalys|lstZ04_Fournisseur_TxtBox|^0*[1-9]\\d*$|brak-itm8-604|8000",
                "WEBIFVALUE|Mercalys|chkZ03_Prioritaire_CheckBox1|^nie$|priorytet-604|1000",
                "WEBCLICK|Mercalys|chkZ03_Prioritaire_CheckBox1",
                "WEBIFVALUE|Mercalys|chkZ10_Actif_CheckBox1|^nie$|aktywny-604|1000",
                "WEBCLICK|Mercalys|chkZ10_Actif_CheckBox1",
                "WEBDIALOG|okno dialogowe strony|Minimalna cena|Fermer|500",
                "WEBVALUE|Mercalys|chkZ03_Prioritaire_CheckBox1|^tak$",
                "WEBVALUE|Mercalys|chkZ10_Actif_CheckBox1|^tak$",
                "WEBCLICK|Mercalys|btnB4_Valider_LnkBouton",
                "IFDIALOG|okno dialogowe strony|Minimalna cena|Fermer|pytanie-604|1000",
                "WEBIFSEEN|Les Mousquetaires|Oui|powrot-604|5000",
                "LABEL|pytanie-604",
                "WEBWAIT|Les Mousquetaires|Oui|zachowa;Utworzy;stratami|30000",
                "WEBDIALOG|Les Mousquetaires|stratami|Oui|1500",
                "IFDIALOG|Les Mousquetaires|zachowa|Oui|nowy-604|5000",
                "WEBDIALOG|Les Mousquetaires|stratami|Oui|2000",
                "WEBDIALOG|okno dialogowe strony|Minimalna cena|Fermer|2000",
                "LABEL|powrot-604",
                "WEBCLICK|Mercalys|btnB1_Retour_LnkBouton",
                "WEBCLICK|Mercalys|btnB2_RAZ_LnkBouton",
                "LABEL|koniec-604",
                "WEBKEY|Mercalys|txtZ1_CodeITM_TxtBox|^a99000800{Enter}");
    }

    /** ZER. dopiero po artykule: na pustej karcie jest wyłączony (10023, 25.11.2026: makro stawało na początku). */
    @Test
    void clearsOnlyLoadedCard() {
        List<String> lines = List.of(macro.split("\r\n"));
        assertThat(lines.indexOf("WEBCLICK|Mercalys|btnB2_RAZ_LnkBouton"))
                .isGreaterThan(lines.indexOf("WEBKEY|Mercalys|txtZ02_Itm_TxtBox|^a61509966{Tab}"));
        for (int index = 0; index < lines.size(); index++) {
            if (lines.get(index).equals("WEBCLICK|Mercalys|btnB2_RAZ_LnkBouton")) {
                assertThat(lines.get(index - 1)).startsWith("WEBIFVALUE|Mercalys|txtZ6_Libelle_TxtBox|\\S|pusta-");
            }
        }
        assertThat(lines).contains("LABEL|pusta-604", "LABEL|pusta-99000800");
    }

    /** „Kody CN, GTU i Split Payment są wymagane” po wczytaniu karty: kod CN, zapis karty i dopiero ITM8. */
    @Test
    void entersCnCodeWhenCardRequiresIt() {
        assertThat(List.of(macro.split("\r\n"))).containsSubsequence(
                "WEBKEY|Mercalys|txtZ1_CodeITM_TxtBox|^a604{Enter}",
                "WEBIFSEEN|okno dialogowe strony|Fermer|cn-jest-604|500",
                "IFDIALOG|okno dialogowe strony|Kody CN|Fermer|cn-jest-604|100",
                "WEBIFVALUE|Mercalys|txtZ4_CodeEAN_TxtBox|^0*5900983005014$|inny-ean-604|3000",
                "WEBCLICK|Mercalys|Lnk_CodeCN_LnkAviso",
                "WEBPAGE|Mercalys|ar-e131|txt_CodeCn_TxtBox|30000",
                "WEBKEY|Mercalys|txt_CodeCn_TxtBox|^a99999980",
                "WEBIFVALUE|Mercalys|txt_CodeCn_TxtBox|^\\s*99999980\\s*$|brak-cn-604|5000",
                "WEBKEY|Mercalys|txt_CodeCn_TxtBox|{Enter}",
                "KEY|{Enter}",
                "WEBDIALOG|Les Mousquetaires|zachowa;Utworzy|Oui|10000",
                "WEBCLICK|Mercalys|btn_Retour_LnkBouton",
                "WEBCLICK|Mercalys|btnB6_Valider_LnkBouton",
                "IFDIALOG|Les Mousquetaires|zachowa;stratami|Oui|brak-cn-604|30000",
                "WEBDIALOG|Les Mousquetaires|zachowa;stratami|Oui|1500",
                "LABEL|cn-jest-604",
                "WEBCLICK|Mercalys|lnkZ1_CodeITM_LnkAviso");
    }

    /** „VAT … 5 % nie jest już dozwolony przez dowiązany kod CN”: kod CN, potem kod stawki z komunikatu i zapis karty. */
    @Test
    void setsVatFromAlertAfterCnCode() {
        assertThat(List.of(macro.split("\r\n"))).containsSubsequence(
                "IFDIALOG|okno dialogowe strony|VAT 5 %|Fermer|nie-vat5-604|100",
                "WEBIFVALUE|Mercalys|txtZ4_CodeEAN_TxtBox|^0*5900983005014$|inny-ean-604|3000",
                "WEBKEY|Mercalys|txt_CodeCn_TxtBox|^a99999980",
                "WEBCLICK|Mercalys|btn_Retour_LnkBouton",
                "WEBKEY|Mercalys|lstZ22_CodeTVA_TxtBox|^a6{Tab}",
                "WEBIFVALUE|Mercalys|lstZ22_CodeTVA_TxtBox|^\\s*0*6\\s*$|brak-vat-604|5000",
                "WEBIFSEEN|ahk_id 1|brak|zapis-cn-604|0|VAT z komunikatu na karcie 604: 5 %",
                "IFDIALOG|okno dialogowe strony|VAT 8 %|Fermer|nie-vat8-604|100",
                "WEBKEY|Mercalys|lstZ22_CodeTVA_TxtBox|^a2{Tab}",
                "IFDIALOG|okno dialogowe strony|VAT 23 %|Fermer|nie-vat23-604|100",
                "WEBKEY|Mercalys|lstZ22_CodeTVA_TxtBox|^a1{Tab}",
                "IFDIALOG|okno dialogowe strony|dozwolony|Fermer|sam-cn-604|100",
                "LABEL|sam-cn-604",
                "LABEL|zapis-cn-604",
                "WEBCLICK|Mercalys|btnB6_Valider_LnkBouton",
                "LABEL|cn-jest-604");
        assertThat(CadPriorityMacro.skipped("VAT z komunikatu na karcie 604: 5 %")).isEmpty();
    }

    /** Odtwarzacz szuka etykiety tylko w przód, a linie dzieli po znaku |. */
    @Test
    void everyJumpHasLaterLabel() {
        List<String> lines = List.of(macro.split("\r\n"));
        Set<String> commands = new HashSet<>(Set.of("WEBIFVALUE", "IFDIALOG", "WEBIFSEEN"));
        for (int index = 0; index < lines.size(); index++) {
            String[] parts = lines.get(index).split("\\|");
            if (commands.contains(parts[0])) {
                String label = parts[parts[0].equals("WEBIFSEEN") ? 3 : 4];
                assertThat(lines.subList(index + 1, lines.size())).contains("LABEL|" + label);
            }
        }
        assertThat(Arrays.stream(macro.split("\r\n")).filter(line -> line.startsWith("LABEL|")).toList())
                .doesNotHaveDuplicates();
    }

    /** „Ten kod ITM jest już przyznany” (10023, 25.11.2026): komunikat zamknięty, karta pominięta do ręcznej poprawy. */
    @Test
    void skipsItm8AssignedToAnotherCard() {
        String reason = "Pominięto 604: " + CadPriorityMacro.ASSIGNED_ELSEWHERE + " (61509966), popraw ręcznie";
        assertThat(List.of(macro.split("\r\n"))).containsSubsequence(
                "WEBKEY|Mercalys|txtZ02_Itm_TxtBox|^a61509966{Tab}",
                "WEBIFVALUE|Mercalys|lstZ04_Fournisseur_TxtBox|^0*[1-9]\\d*$|brak-itm8-604|8000",
                "IFDIALOG|okno dialogowe strony|przyznany|Fermer|wolny-604|700",
                "WEBIFSEEN|ahk_id 1|brak|wyjscie-604|0|" + reason,
                "LABEL|wolny-604",
                "WEBCLICK|Mercalys|btnB4_Valider_LnkBouton",
                "LABEL|brak-itm8-604",
                "IFDIALOG|okno dialogowe strony|przyznany|Fermer|brak-itm8-bez-karty-604|700",
                "WEBIFSEEN|ahk_id 1|brak|wyjscie-604|0|" + reason,
                "LABEL|brak-itm8-bez-karty-604",
                "LABEL|wyjscie-604");
        String failure = CadPriorityMacro.skipped(reason).get("604");
        assertThat(CadPriorityMacro.assignedElsewhere(failure)).isTrue();
        assertThat(CadPriorityMacro.assignedElsewhere("ITM8 61509966 nie ma jeszcze w Mercalys")).isFalse();
    }

    @Test
    void readsSkippedAndCompletedFromResult() {
        assertThat(CadPriorityMacro.skipped("Pominięto 604: ITM8 61509966 nie ma jeszcze w Mercalys\r\n"
                + "Pominięto 99000800: na karcie jest inny EAN niż w kartotece\r\n"))
                .isEqualTo(Map.of("604", "ITM8 61509966 nie ma jeszcze w Mercalys",
                        "99000800", "na karcie jest inny EAN niż w kartotece"));
        List<String> lines = List.of(macro.split("\r\n"));
        // Numer linii odtwarzacza: od 1, z linią identyfikatora dołożoną przez agenta.
        int secondCard = lines.indexOf("WEBKEY|Mercalys|txtZ1_CodeITM_TxtBox|^a99000800{Enter}") + 2;
        assertThat(CadPriorityMacro.completed(macro, "Nie ma pola.\n\nMakro zatrzymane na linii " + secondCard + ":"))
                .containsExactly("604");
        int firstCard = lines.indexOf("LABEL|koniec-604") + 1;
        assertThat(CadPriorityMacro.completed(macro, "Makro zatrzymane na linii " + firstCard + ":")).isEmpty();
        assertThat(CadPriorityMacro.completed(macro, "Komputer przestał odpowiadać")).isEmpty();
    }
}
