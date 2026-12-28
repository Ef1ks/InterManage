package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.LocalDate;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.agent.component.ProtocolMacro;
import com.intermanage.backend.common.component.ProtoFile;
import com.intermanage.backend.store.entity.ProtocolKind;

class ProtocolMacroTests {

    @Test
    void stationIsReadableTokenThatFitsFileName() {
        String station = ProtoFile.protocolStation();
        assertThat(station).matches("IM[A-Z2-9]{6}");
        ProtocolMacro.File file = ProtocolMacro.file(ProtoFile.fileName(4, station, "jan.kowalski"));
        assertThat(file).isNotNull();
        assertThat(file.kind()).isEqualTo(ProtocolKind.DONATION);
        assertThat(file.station()).isEqualTo(station);
    }

    @Test
    void onlyOurProtocolFilesAreAccepted() {
        assertThat(ProtocolMacro.file("PROTO1_20261210_212000_10023_jan.Traite0")).isNull();
        assertThat(ProtocolMacro.file("PROTO7_20261210_212000_IMABCDEF_jan.Traite0")).isNull();
        assertThat(ProtocolMacro.file("PROTO6_20261210_212000_IMABCDEF_jan.Traite0").kind())
                .isEqualTo(ProtocolKind.TRANSFER);
        assertThat(ProtocolMacro.file("..\\PROTO1_20261210_212000_IMABCDEF_jan.Traite0")).isNull();
    }

    @Test
    void macroCreatesProtocolLoadsFileByStationAndPrintsCopies() {
        ProtocolMacro.File file = ProtocolMacro.file("PROTO1_20261210_212000_IMABCDEF_jan.Traite0");
        String macro = ProtocolMacro.build(file, "N:\\AVISOCONFIG\\BACKUP", LocalDate.of(2026, 12, 10), 2);

        assertThat(macro).contains(
                "FILEWAIT|N:\\AVISOCONFIG\\BACKUP|^PROTO1_20261210_212000_IMABCDEF_jan\\.traite[0-9]+$|",
                "WEBKEY|Mercalys|lstZ2_TypeProtocole_TxtBox|^a1{Enter}",
                "WEBKEY|Mercalys|txdZ6_DateEcheance_TxtBox|^a101226{Tab}",
                "WEBCLICK|Mercalys|btnB7_Portable_LnkBouton",
                "WEBCLICK|Mercalys|btnHistorique_LnkBouton",
                "|dgHisto|i)(?<![A-Z0-9])IMABCDEF(?![A-Z0-9])|ImgButtonTraiter_ImageButton1|brak-pliku|",
                "WEBWAIT|Les Mousquetaires|Fermer|Brak b|",
                "WEBCLICK|Mercalys|btnB3_Cloturer_LnkBouton",
                "PDFPRINTALL|ahk_class AcrobatSDIWindow|60000|2",
                "WEBWAIT|Les Mousquetaires|Oui|poprawny|");
        // RetiloDo 1.08 bierze makro od agenta tylko z poleceniem z jego listy na początku (Player.IsMacro, bez
        // FILE…): inaczej kasuje plik, a agent zgłasza „nie podjął makra”.
        assertThat(Pattern.compile("^(\\s*(#[^\\n]*)?\\r?\\n)*\\s*(#[^\\n]*\\r?\\n\\s*)*"
                + "(ASK|CLICK|TEXT|KEY|SLEEP|WEB[A-Z]+|WIN[A-Z]+|EXCEL[A-Z]+|PDF[A-Z]+)\\s*[|;]",
                Pattern.CASE_INSENSITIVE).matcher("#RESULT|" + "0".repeat(32) + "\r\n" + macro).find()).isTrue();
        // Pierwszy klik w menu mógł tylko zamknąć otwarty panel: bez pola typu makro klika drugi raz.
        assertThat(macro).contains("WEBCLICK|Mercalys|mnTv_VENTE_ve-e040_GestionProtocole\r\n"
                + "WEBIFSEEN|Mercalys|lstZ2_TypeProtocole_TxtBox|menu-jeszcze-raz|10000\r\nWEBGOTO|protokol\r\n"
                + "LABEL|menu-jeszcze-raz\r\n", "LABEL|protokol\r\nWEBWAIT|Mercalys|lstZ2_TypeProtocole_TxtBox|");
        // Kolejność: wczytanie pliku, Zakończ, wydruk, pytanie o poprawny wydruk.
        assertThat(macro.indexOf("FILEWAIT")).isLessThan(macro.indexOf("lstZ2_TypeProtocole_TxtBox"));
        assertThat(macro.indexOf("Brak b")).isLessThan(macro.indexOf("btnB3_Cloturer_LnkBouton"));
        assertThat(macro.indexOf("PDFPRINTALL")).isLessThan(macro.indexOf("poprawny"));
        // Każda linia: polecenie i pola rozdzielone |, bez | w wyrażeniach (dzieli linię).
        for (String line : macro.split("\r\n")) {
            assertThat(line).matches("^(#.*|[A-Z]+(\\|.*)?)$");
        }
        // Wyrażenie FILEWAIT działa w .NET (bez \Q…\E) i trafia w sam plik w folderze: Mercalys go nie wczytuje sam
        // (11.12.2026 leżał z .Traite0), końcówkę zmienia dopiero opracowanie w historii przenośnego.
        String fileRegex = macro.lines().filter(line -> line.startsWith("FILEWAIT|")).findFirst().orElseThrow()
                .split("\\|")[2];
        Pattern pattern = Pattern.compile(fileRegex, Pattern.CASE_INSENSITIVE);
        assertThat(pattern.matcher("PROTO1_20261210_212000_IMABCDEF_jan.Traite0").matches()).isTrue();
        assertThat(pattern.matcher("PROTO1_20261210_212000_IMABCDEF_jan.Traite1").matches()).isTrue();
        assertThat(pattern.matcher("PROTO1_20261210_212000_IMABCDEG_jan.Traite0").matches()).isFalse();
    }

    @Test
    void withoutPrintPdfIsOnlyClosed() {
        ProtocolMacro.File file = ProtocolMacro.file("PROTO6_20261210_212000_IMABCDEF_jan.Traite0");
        String macro = ProtocolMacro.build(file, "N:\\AVISOCONFIG\\BACKUP", LocalDate.of(2026, 12, 10), 0);
        assertThat(macro).doesNotContain("PDFPRINTALL").contains("WINCLOSEALL|ahk_class AcrobatSDIWindow|60000")
                .contains("^a6{Enter}");
        assertThatThrownBy(() -> ProtocolMacro.build(file, "N:\\X", LocalDate.of(2026, 12, 10), 10))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
