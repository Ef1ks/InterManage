package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.PdfPages;
import com.intermanage.backend.portal.component.PortalPages;
import com.intermanage.backend.portal.component.PortalSchedule;

/**
 * Odczyt stron portalu i harmonogram sprawdzeń. Strony z prawdziwego portalu (zapisane w przeglądarce sklepu 10023,
 * katalog {@code pliki/} poza repozytorium) sprawdzamy, gdy leżą na dysku.
 */
class PortalPagesTests {

    private static final Path FILES = Path.of("..", "pliki");
    private final PortalPages pages = new PortalPages();

    @Test
    void readsPromotionalProduceForms() {
        String html = "<select id=\"sa_status\"></select><table><tr><td>ID</td></tr>"
                + produceRow(4017, "SAŁATY - TYDZIEŃ 53", "<div>2026-12-28</div>", "2026-12-21 08:00:00")
                + produceRow(4040, "GAZETKA TYDZIEŃ 01 (OBOWIĄZUJE 05.01.2027 - 13.01.2027)",
                        "<div>2027-01-04<div>2027-01-06</div></div>", "2026-12-22 07:59:00")
                + produceRow(4030, "GAZETKA - ZIEMNIAK (OBOWI&#260;ZUJE 02.01.2027- 04.01.2027)",
                        "<div>2026-12-30</div>", "2026-12-22 07:59:00")
                + produceRow(4099, "GAZETKA (OBOWIĄZUJE 02.01.2027 - 04.01.2028)", "", "2026-12-22 07:59:00")
                + "</table><a href=\"https://www.grupamuszkieterow.pl/go.live.php/PL-H3408/imc/-/1/\">następna »</a>";
        List<PortalPages.ProduceForm> forms = pages.produceForms(html);
        assertThat(forms).extracting(PortalPages.ProduceForm::number).containsExactly(4017, 4040, 4030);
        // Stała oferta: rozrzut w poniedziałek to dostawa we wtorek, tydzień do następnego poniedziałku.
        PortalPages.ProduceForm offer = forms.getFirst();
        assertThat(offer.promotional()).isFalse();
        assertThat(offer.validFrom()).isEqualTo(LocalDate.of(2026, 12, 29));
        assertThat(offer.validTo()).isEqualTo(LocalDate.of(2027, 1, 4));
        PortalPages.ProduceForm leaflet = forms.get(1);
        assertThat(leaflet.promotional()).isTrue();
        assertThat(leaflet.validFrom()).isEqualTo(LocalDate.of(2027, 1, 5));
        assertThat(leaflet.validTo()).isEqualTo(LocalDate.of(2027, 1, 13));
        assertThat(leaflet.dispatches()).containsExactly(LocalDate.of(2027, 1, 4), LocalDate.of(2027, 1, 6));
        assertThat(leaflet.orderUntil()).isEqualTo(LocalDate.of(2026, 12, 22).atTime(7, 59));
        assertThat(leaflet.url()).isEqualTo(
                "https://www.grupamuszkieterow.pl/go.live.php?launch_modul=sowa&launch_modul_macro=imc-pdf&id=4040");
        assertThat(pages.nextProducePage(html, 0)).endsWith("/PL-H3408/imc/-/1/");
        assertThat(pages.nextProducePage(html, 1)).isNull();
        // Portal oddaje link względny, pełny robi z niego dopiero przeglądarka przy zapisie strony.
        assertThat(pages.nextProducePage(html.replace(PortalPages.BASE, ""), 0))
                .isEqualTo(PortalPages.BASE + "go.live.php/PL-H3408/imc/-/1/");
        assertThat(PortalPages.absolute("go.live.php/PL-H1/x.html")).isEqualTo(PortalPages.BASE + "go.live.php/PL-H1/x.html");
        assertThat(pages.sowaLoggedOut("<div class=\"sowa_login\"><input name=\"login\"></div>")).isTrue();
    }

    private static String produceRow(int id, String title, String deliveries, String until) {
        return "<tr>\n<td>" + id + "</td>\n<td><strong>" + title + "</strong><br><em>Zamówienie</em></td><td>"
                + deliveries + "</td><td>" + until + "</td><td><a href=\"https://www.grupamuszkieterow.pl/go.live.php"
                + "?launch_modul=sowa&amp;launch_modul_macro=imc-pdf&amp;id=" + id + "\"></a></td></tr>";
    }

    /** Prawdziwa lista IMC i PDF-y sklepu 10023 z 21.12.2026. */
    @Test
    void readsRealProduceListAndPdf() throws IOException {
        Path list = FILES.resolve("imc.html");
        Path login = FILES.resolve("imc_log.html");
        Path pdf = FILES.resolve("lista_produktow_ (2).pdf");
        Assumptions.assumeTrue(Files.exists(list) && Files.exists(login) && Files.exists(pdf), "Lista IMC w pliki/");
        String html = Files.readString(list, StandardCharsets.UTF_8);
        assertThat(pages.loggedOut(html) || pages.sowaLoggedOut(html)).isFalse();
        List<PortalPages.ProduceForm> forms = pages.produceForms(html);
        assertThat(forms).hasSize(30);
        assertThat(forms).filteredOn(PortalPages.ProduceForm::promotional).extracting(PortalPages.ProduceForm::number)
                .containsExactly(4030, 4031, 4032, 4034, 4035, 4036, 4037, 4038, 4039, 4040, 4041);
        assertThat(forms).filteredOn(form -> form.number() == 4041).first()
                .satisfies(form -> assertThat(form.dispatches()).hasSize(4));
        assertThat(pages.sowaLoggedOut(Files.readString(login, StandardCharsets.UTF_8))).isTrue();
        assertThat(PdfPages.text(Files.readAllBytes(pdf))).contains("0638887", "2196000000008", "1,29", "1.99");
    }

    @Test
    void readsReportLinksRelativeAndAbsolute() {
        String html = "<a href=\"?launch_macro=download-file&amp;idpage=5656&amp;file="
                + "ZGF0YS9yYXBvcnR5L3d5a2F6aW5jeWRlbnRvdy8xMDAyM18yNjEyMDlfMjYxMjA5X1dfTlNfSU5DWURFTlRZLnhsc3g=\">"
                + "<img src=\"x.png\"></a>"
                + "<a href=\"https://www.grupamuszkieterow.pl/?launch_macro=download-file&amp;idpage=114&amp;file="
                + "ZGF0YS9yYXBvcnR5L1dpZXJub3NjLzEwMDIzXzI2MDEwMV8yNjEyMDdfV19XaWVybm9zYy54bHM=\">Pobierz</a>";
        List<PortalPages.ReportFile> files = pages.reportFiles(html);
        assertThat(files).extracting(PortalPages.ReportFile::fileName)
                .containsExactly("10023_261209_261209_W_NS_INCYDENTY.xlsx", "10023_260101_261207_W_Wiernosc.xls");
        assertThat(files.getFirst().path()).isEqualTo("data/raporty/wykazincydentow/10023_261209_261209_W_NS_INCYDENTY.xlsx");
        assertThat(files.getFirst().url()).isEqualTo("https://www.grupamuszkieterow.pl/?launch_macro=download-file"
                + "&idpage=5656&file=ZGF0YS9yYXBvcnR5L3d5a2F6aW5jeWRlbnRvdy8xMDAyM18yNjEyMDlfMjYxMjA5X1dfTlNfSU5DWURFTlRZLnhsc3g=");
        assertThat(pages.loggedOut(html)).isFalse();
        assertThat(pages.loggedOut("<input type=\"text\" name=\"f_usr_login_nick\">")).isTrue();
    }

    @Test
    void readsNamedFilesAndLeafletPagesFromMenu() {
        String html = "<a href=\"?launch_macro=html-download-file&amp;file=MTM1MzAy\"><img src=\"excel.png\"></a>"
                + "<strong><a href=\"?launch_macro=html-download-file&amp;file=MTM1MzAy\">UTRZYMYWANIE CEN Gazetka "
                + "nr 50_2026 BOŻE NARODZENIE 3 + ceny - aktualizacja 10.12.2026.xlsx</a></strong>"
                + "<a class=\"submit1\" href=\"?launch_macro=html-download-file&amp;file=MTM1MzAy\">Pobierz</a>"
                + "<a href=\"https://www.grupamuszkieterow.pl/PL-H6418/akcje-i-promocje/gazetki-promocyjne-dla-klienta/"
                + "gazetka-512026-wszystkie-sklepy.html\">Gazetka 51/2026 Wszystkie sklepy</a>"
                + "<a href=\"https://www.grupamuszkieterow.pl/PL-H5204/x.html\">GAZETKA 50/2026 MIĘSO ILOŚCI</a>"
                + "<a href=\"https://evil.example/PL-H1/x.html\">Gazetka 52/2026 Wszystkie sklepy</a>";
        assertThat(pages.namedFiles(html)).singleElement().satisfies(file -> {
            assertThat(file.id()).isEqualTo("135302");
            assertThat(file.name()).endsWith("aktualizacja 10.12.2026.xlsx");
            assertThat(file.url()).isEqualTo("https://www.grupamuszkieterow.pl/?launch_macro=html-download-file&file=MTM1MzAy");
        });
        assertThat(pages.leafletPages(html)).singleElement().satisfies(page -> {
            assertThat(page.number()).isEqualTo(51);
            assertThat(page.year()).isEqualTo(2026);
        });
    }

    @Test
    void realPagesFromPortal() throws IOException {
        Path incidents = FILES.resolve("WYKAZ INCYDENTÓW TEST - Muszkieterowie.html");
        Path loyalty = FILES.resolve("Wierność - Muszkieterowie.html");
        Path leaflet = FILES.resolve("Gazetka 50_2026 Wszystkie sklepy - Muszkieterowie.html");
        Assumptions.assumeTrue(Files.exists(incidents) && Files.exists(loyalty) && Files.exists(leaflet),
                "Strony portalu w pliki/");
        List<PortalPages.ReportFile> incidentFiles = pages.reportFiles(Files.readString(incidents, StandardCharsets.UTF_8));
        assertThat(incidentFiles).hasSizeGreaterThan(20)
                .allSatisfy(file -> assertThat(file.path()).startsWith("data/raporty/wykazincydentow/10023_"));
        assertThat(incidentFiles).extracting(PortalPages.ReportFile::fileName)
                .contains("10023_261209_261209_W_NS_INCYDENTY.xlsx", "10023_261209_261209_W_NS_INCYDENTY.pdf");

        assertThat(pages.reportFiles(Files.readString(loyalty, StandardCharsets.UTF_8)))
                .extracting(PortalPages.ReportFile::fileName)
                .contains("10023_260101_261207_W_Wiernosc.xls", "10023_260101_261201_W_Wiernosc.xls");

        String leafletHtml = Files.readString(leaflet, StandardCharsets.UTF_8);
        assertThat(pages.namedFiles(leafletHtml)).extracting(PortalPages.NamedFile::name)
                .anyMatch(name -> name.startsWith("UTRZYMYWANIE CEN Gazetka nr 50_2026") && name.endsWith(".xlsx"));
        assertThat(pages.leafletPages(leafletHtml)).extracting(page -> page.number() + "/" + page.year())
                .contains("50/2026", "51/2026", "1/2027");
    }

    @Test
    void everyStoreHasItsOwnHourInsideWindow() {
        LocalDate day = LocalDate.of(2026, 12, 10);
        Set<LocalTime> slots = new HashSet<>();
        for (int i = 0; i < 20; i++) {
            LocalTime slot = PortalSchedule.storeSlot(UUID.randomUUID(), day);
            assertThat(slot).isBetween(LocalTime.of(8, 0), LocalTime.of(13, 59));
            slots.add(slot);
        }
        assertThat(slots).hasSizeGreaterThan(15);
        UUID store = UUID.randomUUID();
        // Stała dla sklepu w danym dniu, a z dnia na dzień przesuwa się najwyżej o pół godziny.
        assertThat(PortalSchedule.storeSlot(store, day)).isEqualTo(PortalSchedule.storeSlot(store, day));
        long minutes = Math.abs(java.time.Duration.between(PortalSchedule.storeSlot(store, day),
                PortalSchedule.storeSlot(store, day.plusDays(1))).toMinutes());
        assertThat(minutes).isLessThanOrEqualTo(30);
        assertThat(PortalSchedule.networkSlots(day)).hasSize(5).isSorted()
                .allSatisfy(slot -> assertThat(slot).isBetween(LocalTime.of(8, 40), LocalTime.of(17, 20)));
        // Plik wystawiony w środę o 10:00 łapie sprawdzenie ok. 11, nie popołudniowe.
        LocalTime second = PortalSchedule.networkSlots(day).get(1);
        assertThat(second).isBetween(LocalTime.of(10, 40), LocalTime.of(11, 20));
        assertThat(PortalSchedule.lastNetworkSlot(day, LocalTime.of(8, 30))).isNull();
        assertThat(PortalSchedule.lastNetworkSlot(day, second)).isEqualTo(second);
        // Utrzymywanie cen: od poniedziałku (7.12.2026) do czwartku (10.12), bez piątku.
        assertThat(PortalSchedule.networkDay(LocalDate.of(2026, 12, 7))).isTrue();
        assertThat(PortalSchedule.networkDay(day)).isTrue();
        assertThat(PortalSchedule.networkDay(LocalDate.of(2026, 12, 11))).isFalse();
    }

    @Test
    void loyaltyIsLookedForFromDayAfterExpectedPeriodEndThenDaily() {
        LocalDate last = LocalDate.of(2026, 12, 7);
        assertThat(PortalSchedule.loyaltyDue(null, last)).isTrue();
        assertThat(PortalSchedule.loyaltyDue(last, LocalDate.of(2026, 12, 14))).isFalse();
        assertThat(PortalSchedule.loyaltyDue(last, LocalDate.of(2026, 12, 15))).isTrue();
        assertThat(PortalSchedule.loyaltyDue(last, LocalDate.of(2026, 12, 19))).isTrue();
        assertThat(PortalSchedule.weekKey(LocalDate.of(2026, 12, 10))).isEqualTo(202650);
        assertThat(PortalSchedule.weekKey(LocalDate.of(2027, 1, 7))).isEqualTo(202701);
    }
}
