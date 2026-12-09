package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.plucard.component.PluPriorityMacro;

/** Makro PLU na kodzie priorytetowym: kolejność kroków, przeniesienie Karty PLU i wynik makra. */
class PluPriorityMacroTests {

    private static final PluPriorityMacro.Settings SETTINGS = new PluPriorityMacro.Settings("1", "83");

    @Test
    void oldPluIsReadDeletedAndCreatedOnPriorityCode() {
        String macro = PluPriorityMacro.build(List.of(new PluPriorityMacro.Item("0000007101500", "2429843000000",
                "*SER PIORKO", List.of("2429840000000"))), SETTINGS);
        List<String> lines = Arrays.asList(macro.split("\r\n"));

        int oldRow = lines.indexOf("WEBIFDBLROW|Mercalys|dgDetail|2429840000000|nie-1-7101500|3000");
        int readCard = lines.indexOf("WEBREAD|Mercalys|txtZ15_Composition_TxtBox|SKLAD|^[\\s\\S]*$|30000");
        int delete = lines.indexOf("WEBCLICK|Mercalys|btnB7_SupprimerPLU_LnkBouton");
        int confirm = lines.indexOf("WEBWAIT|Les Mousquetaires|Oui|Usuni|30000");
        int moved = lines.indexOf("LABEL|przenies-7101500");
        int newCode = lines.lastIndexOf("WEBREAD|Mercalys|txeZ14_ToucheBalance_TxtBox|PLU|^[1-9]\\d{0,3}$|15000|1");
        int copy = lines.indexOf("WEBSET|Mercalys|txtZ15_Composition_TxtBox|%SKLAD%|30000");
        assertThat(oldRow).isPositive();
        assertThat(readCard).isGreaterThan(oldRow);
        assertThat(delete).isGreaterThan(readCard);
        assertThat(confirm).isEqualTo(delete + 1);
        assertThat(newCode).isGreaterThan(moved);
        assertThat(copy).isGreaterThan(newCode);
        // Bez starego PLU nowe idzie bez tekstów Karty PLU (jedno WEBSET składu, w gałęzi przeniesienia).
        assertThat(lines.stream().filter(line -> line.startsWith("WEBSET|Mercalys|txtZ15_"))).hasSize(1);
        assertThat(lines).contains("WEBSET|Mercalys|txtZ1_Commentaire1_TxtBox|KOD: %PLU%|30000",
                "WEBKEY|Mercalys|lstZ37_FormatEtiq_TxtBox|^a83{Tab}", "LABEL|koniec-7101500", "#ENDSTEPS");
        // Każde LABEL jest tylko raz, a każdy przeskok ma swoje LABEL.
        List<String> labels = lines.stream().filter(line -> line.startsWith("LABEL|")).toList();
        assertThat(labels).doesNotHaveDuplicates();
        lines.stream().filter(line -> line.startsWith("WEBIF") || line.startsWith("WEBGOTO"))
                .map(line -> line.split("\\|"))
                .map(parts -> parts[0].equals("WEBIFSEEN") ? parts[3]
                        : parts[0].equals("WEBGOTO") ? parts[1] : parts[4])
                .forEach(label -> assertThat(labels).contains("LABEL|" + label));
    }

    @Test
    void readsSkippedAndCompletedArticles() {
        String macro = PluPriorityMacro.build(List.of(
                new PluPriorityMacro.Item("0000007101500", "2429843000000", "SER", List.of()),
                new PluPriorityMacro.Item("0000007101501", "2405770000000", "SZYNKA", List.of())), SETTINGS);
        assertThat(PluPriorityMacro.skipped("Artykuł 7101500: kod PLU już jest\nPominięto 7101501: karta z EAN-em "
                + "2405770000000 się nie otworzyła")).containsOnlyKeys("7101501");
        int end = Arrays.asList(macro.split("\r\n")).indexOf("LABEL|koniec-7101500");
        assertThat(PluPriorityMacro.completed(macro, "Makro zatrzymane na linii " + (end + 5)))
                .containsExactly("7101500");
    }
}
