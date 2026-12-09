package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.InputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.common.component.XlsReader;
import com.intermanage.backend.mea.component.MeaFormParser;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Formularz MEA z nowego API portalu ({@code /api/mea2/mea/}): prawdziwe odpowiedzi z 10023 z 9.12.2026 (bez obrazków
 * oznaczeń i danych sprzedaży sklepu), jak {@code AnalizujJsonMea} w eMEA 1.0.26.1129.
 */
class MeaFormParserTests {

    private final JsonMapper json = JsonMapper.builder().build();

    private JsonNode resource(String name) throws Exception {
        try (InputStream in = getClass().getResourceAsStream(name)) {
            return json.readTree(in);
        }
    }

    /** MEA 81534 z nowego API daje to samo co dawny plik formularza (xls/mea-81534.xls). */
    @Test
    void readsRealForm() throws Exception {
        MeaFormParser.Form form = new MeaFormParser().parse(resource("/mea/mea2-81534.json"));

        assertThat(form.number()).isEqualTo("81534");
        assertThat(form.title()).isEqualTo("MEA FRANCJA T51 KANWA-FRAIS-");
        assertThat(form.promoFrom()).isEqualTo(LocalDate.of(2026, 12, 17));
        assertThat(form.promoTo()).isEqualTo(LocalDate.of(2026, 12, 23));
        assertThat(form.reservationTo()).isEqualTo(LocalDate.of(2026, 11, 17));
        // eMEA: „R1: 2026-12-14 poniedziałek”, pozostałe rozrzuty puste.
        assertThat(form.dispatches()).isEqualTo(List.of(LocalDate.of(2026, 12, 14)));
        assertThat(form.lines()).hasSize(43);

        MeaFormParser.Line first = form.lines().get(0);
        assertThat(first.lp()).isEqualTo(1);
        assertThat(first.meaItm8()).isEqualTo("61665965");
        assertThat(first.ean()).isEqualTo("3410280146584");
        assertThat(first.name()).isEqualTo("SER CAMEMBERT 23.5%TL.240G");
        assertThat(first.brand()).isEqualTo("TOP BUDGET");
        assertThat(first.unitsPerPack()).isEqualTo(30);
        assertThat(first.packsPerPallet()).isEqualTo(72);
        assertThat(first.vatPercent()).isEqualTo(5);
        assertThat(first.guaranteedDays()).isEqualTo(11);
        assertThat(first.purchasePrice()).isEqualByComparingTo(new BigDecimal("6.03"));
        assertThat(first.shelfPrice()).isEqualByComparingTo(new BigDecimal("8.99"));
        assertThat(first.margin()).isEqualByComparingTo(new BigDecimal("28.15"));
        assertThat(first.parallelItm8()).isNull();
        assertThat(first.stand()).isFalse();
        assertThat(first.standItm8()).isNull();
        assertThat(form.lines()).extracting(MeaFormParser.Line::lp)
                .containsExactlyElementsOf(java.util.stream.IntStream.rangeClosed(1, 43).boxed().toList());
    }

    /** MEA 52874: standy są w formularzu wprost (stand, stand_itm), a oznaczenia pozycji idą do uwag. */
    @Test
    void readsStandsAndMarks() throws Exception {
        MeaFormParser.Form form = new MeaFormParser().parse(resource("/mea/mea2-52874.json"));

        assertThat(form.lines()).hasSize(27);
        MeaFormParser.Line first = form.lines().get(0);
        assertThat(first.note()).isEqualTo("Megapromocja, Bomba Cenowa");

        MeaFormParser.Line stand = form.lines().get(6);
        assertThat(stand.lp()).isEqualTo(7);
        assertThat(stand.meaItm8()).isEqualTo("61655924");
        assertThat(stand.name()).isEqualTo("ST.G.X.STEND WALI ABS LYONS GR");
        assertThat(stand.stand()).isTrue();
        assertThat(stand.standItm8()).isNull();
        assertThat(stand.purchasePrice()).isEqualByComparingTo(new BigDecimal("0.01"));

        assertThat(form.lines().subList(7, 10)).allSatisfy(item -> {
            assertThat(item.stand()).isFalse();
            assertThat(item.standItm8()).isEqualTo("61655924");
            assertThat(item.packsPerPallet()).isEqualTo(999);
        });
        assertThat(form.dispatches()).containsExactly(LocalDate.of(2027, 5, 26));
    }

    /** Rozrzut z pierwszej pozycji, która ma jego datę; równoległy bez zer wiodących; R5+ pomijane (ATHOS ma 4). */
    @Test
    void takesDispatchDatesFromAnyLineAndParallelItem() throws Exception {
        JsonNode body = json.readTree("""
                {"info":"ok","mea":{"numer":"71348","opis":"MEA TEST","promocja_od":"2026-12-17",
                 "promocja_do":"2026-12-23","rezerwacja_od":"2026-12-01","rezerwacja_do":"2026-12-05"},
                 "oznaczenia":[],"ile_produktow":"2","produkty":[
                  {"lp":"1","itm":"61000001","rozrzuty":[{"r":1,"data":null},{"r":2,"data":null}],
                   "rownolegly":{"itm":"06890566","ces":6.69,"pub":7.99,"marza":11.51},"stand":"False",
                   "stand_itm":"None","ces":"5.4999"},
                  {"lp":"2","itm":"61000002","rozrzuty":[{"r":1,"data":"2026-12-14"},{"r":2,"data":"2026-12-19"},
                   {"r":5,"data":"2026-12-22"}],"rownolegly":"None","stand":false,"stand_itm":null}]}
                """);

        MeaFormParser.Form form = new MeaFormParser().parse(body);

        assertThat(form.dispatches()).containsExactly(LocalDate.of(2026, 12, 14), LocalDate.of(2026, 12, 19));
        MeaFormParser.Line first = form.lines().get(0);
        assertThat(first.parallelItm8()).isEqualTo("6890566");
        assertThat(first.parallelPurchasePrice()).isEqualByComparingTo(new BigDecimal("6.69"));
        assertThat(first.purchasePrice()).isEqualByComparingTo(new BigDecimal("5.50"));
        assertThat(first.stand()).isFalse();
        assertThat(first.standItm8()).isNull();
        assertThat(form.lines().get(1).parallelItm8()).isNull();
    }

    @Test
    void rejectsAnswerWithoutForm() throws Exception {
        assertThatThrownBy(() -> new MeaFormParser().parse(json.readTree("{\"info\":\"ok\"}")))
                .isInstanceOf(MeaFormParser.InvalidForm.class);
    }

    /** Dawny formularz z portalu był w Excelu 95 (BIFF7, cp1250); XlsReader dalej go czyta. */
    @Test
    void xlsReaderReadsExcel95() throws Exception {
        byte[] file;
        try (InputStream in = getClass().getResourceAsStream("/xls/mea-81534.xls")) {
            file = in.readAllBytes();
        }
        List<List<String>> rows = new XlsReader().readFirstSheet(file);

        assertThat(rows).anySatisfy(row -> assertThat(row).contains("81534"));
    }
}
