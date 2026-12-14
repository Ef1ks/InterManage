package com.intermanage.backend;

import static org.hamcrest.Matchers.contains;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ProtocolReportIntegrationTests {

    private static final String WASA = "0000000123456";
    private static final String BREAD = "0000000654321";

    /** Październik 2026 porównany z wrześniem. */
    private static final String PERIODS = "from=2026-10-01&to=2026-10-31&previousFrom=2026-09-01&previousTo=2026-09-30";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void groupsProtocolLinesAndComparesPeriods() throws Exception {
        Cookie owner = login();
        String storeId = createStore(owner);
        String nomenclatureImport = jdbc.queryForObject("""
                insert into nomenclature_imports (store_id, file_name, total_rows, created_count, updated_count,
                    missing_count)
                values (?::uuid, 'nomenklatury.pdf', 1, 1, 0, 0) returning id""", String.class, storeId);
        jdbc.update("""
                insert into nomenclatures (store_id, code, level, name, last_import_id)
                values (?::uuid, '01', 'REGION', '01_DELIKATESY', ?::uuid)""", storeId, nomenclatureImport);
        String importId = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_lines, saved_lines, created_count, updated_count, skipped_lines)
                values (?::uuid, 'Zeszyt2.xlsx', timestamp '2026-11-01 08:00:00', date '2026-08-01',
                    date '2026-10-31', 5, 5, 5, 0, 0) returning id""", String.class, storeId);

        String october = insertDocument(storeId, importId, "PL", "PL01", "2026-10-01 10:00");
        insertLine(october, 1, WASA, "WASA", "01 01 01", "2", "-4", "6");
        insertLine(october, 2, BREAD, null, null, "1", "-3", "5");
        String september = insertDocument(storeId, importId, "PL", "PL02", "2026-09-15 10:00");
        insertLine(september, 1, WASA, "WASA", "01 01 01", "1", "-2", "3");
        // Inny protokół nie wchodzi do likwidacji.
        insertLine(insertDocument(storeId, importId, "RWREP", "RW01", "2026-10-02 10:00"), 1, WASA, "WASA",
                "01 01 01", "9", "-90", "100");
        // Ostatnim dostawcą Wasy jest dostawca z przyjęcia, chleba nikt nie przywiózł (dostawca z likwidacji).
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, quantity, purchase_value, supplier_code,
                    supplier_name)
                values (?::uuid, 1, ?, 5, 10, '777', 'NOWY    DOSTAWCA')""",
                insertDocument(storeId, importId, "PZ", "999300", "2026-08-01 00:00"), WASA);

        String base = "/api/stores/" + storeId + "/reports/protocols";
        mvc.perform(get(base).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.protocols.length()").value(6))
                .andExpect(jsonPath("$.protocols[0].kind").value("LIQUIDATION"))
                .andExpect(jsonPath("$.protocols[0].documentType").value("PL"))
                .andExpect(jsonPath("$.protocols[2].kind").value("ADVERTISING"))
                .andExpect(jsonPath("$.protocols[2].documentType").value("RWREK"))
                .andExpect(jsonPath("$.documentsCoveredUntil").value("2026-10-31"));

        mvc.perform(get(base + "/LIQUIDATION?grouping=ARTICLE&" + PERIODS).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total.purchaseValue").value(7))
                .andExpect(jsonPath("$.total.saleValueGross").value(11))
                .andExpect(jsonPath("$.previousTotal.purchaseValue").value(2))
                .andExpect(jsonPath("$.groups.length()").value(2))
                .andExpect(jsonPath("$.groups[0].key").value(WASA))
                .andExpect(jsonPath("$.groups[0].current.quantity").value(2))
                .andExpect(jsonPath("$.groups[0].previous.quantity").value(1))
                .andExpect(jsonPath("$.groups[1].key").value(BREAD));

        mvc.perform(get(base + "/LIQUIDATION?grouping=SUPPLIER&" + PERIODS).cookie(owner))
                .andExpect(jsonPath("$.groups[0].code").value("777"))
                .andExpect(jsonPath("$.groups[0].name").value("NOWY DOSTAWCA"))
                .andExpect(jsonPath("$.groups[1].code").value("501"));

        mvc.perform(get(base + "/LIQUIDATION?grouping=BRAND&from=2026-10-01&to=2026-10-31").cookie(owner))
                .andExpect(jsonPath("$.previousTotal").doesNotExist())
                .andExpect(jsonPath("$.groups[0].name").value("WASA"))
                .andExpect(jsonPath("$.groups[0].previous").doesNotExist())
                .andExpect(jsonPath("$.groups[1].name").value("Bez marki"));

        mvc.perform(get(base + "/LIQUIDATION?grouping=NOMENCLATURE&level=REGION&" + PERIODS).cookie(owner))
                .andExpect(jsonPath("$.groups[0].code").value("01"))
                .andExpect(jsonPath("$.groups[0].name").value("01_DELIKATESY"))
                .andExpect(jsonPath("$.groups[0].articles[0].itm8").value(WASA))
                .andExpect(jsonPath("$.groups[1].name").value("Bez nomenklatury"))
                .andExpect(jsonPath("$.brands[*].name", contains("WASA")));

        // Filtry nomenklatury i marki zawężają linie przed grupowaniem.
        mvc.perform(get(base + "/LIQUIDATION?grouping=ARTICLE&nomenclatures=0101&" + PERIODS).cookie(owner))
                .andExpect(jsonPath("$.groups[*].key", contains(WASA)))
                .andExpect(jsonPath("$.total.purchaseValue").value(4));
        mvc.perform(get(base + "/LIQUIDATION?grouping=NOMENCLATURE&brands=wasa&" + PERIODS).cookie(owner))
                .andExpect(jsonPath("$.groups[*].code", contains("01")));
        mvc.perform(get(base + "/LIQUIDATION?grouping=ARTICLE&nomenclatures=66&" + PERIODS).cookie(owner))
                .andExpect(jsonPath("$.groups").isEmpty())
                .andExpect(jsonPath("$.brands").isEmpty());
        mvc.perform(post(base + "/LIQUIDATION/pdf").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"grouping":"ARTICLE","from":"2026-10-01","to":"2026-10-31",
                                 "nomenclatures":["01"],"brands":["WASA"],"articles":false}"""))
                .andExpect(status().isOk());

        // Wydruk wybranych marek (pusty klucz = „Bez marki”) z porównaniem, z artykułami.
        byte[] pdf = mvc.perform(post(base + "/LIQUIDATION/pdf").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"grouping":"BRAND","from":"2026-10-01","to":"2026-10-31",
                                 "previousFrom":"2026-09-01","previousTo":"2026-09-30",
                                 "groups":["WASA",""],"articles":true}"""))
                .andExpect(status().isOk())
                .andExpect(header().string(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_PDF_VALUE))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(new String(pdf, 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        mvc.perform(post(base + "/LIQUIDATION/pdf").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"grouping":"BRAND","from":"2026-10-01","to":"2026-10-31",
                                 "groups":["NIEZNANA"],"articles":false}"""))
                .andExpect(status().isBadRequest());

        // Dostawcy do kontroli strat: grupa z kolorem, artykuły po ITM8, usunięcie to znacznik.
        String controls = base + "/control-groups";
        String created = mvc.perform(post(controls).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"  Wasa  Polska \",\"color\":\"#0EA5E9\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$[0].name").value("Wasa Polska"))
                .andReturn().getResponse().getContentAsString();
        String controlId = JsonPath.read(created, "$[0].id");
        mvc.perform(post(controls).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"wasa polska\",\"color\":\"red\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post(controls).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Inny\",\"color\":\"czarny\"}"))
                .andExpect(status().isBadRequest());
        mvc.perform(post(controls + "/" + controlId + "/articles").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8s\":[\"" + WASA + "\",\"" + WASA + "\",\"" + BREAD + "\"]}"))
                .andExpect(jsonPath("$[0].itm8s.length()").value(2));
        mvc.perform(post(controls + "/" + controlId + "/articles/remove").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"itm8s\":[\"" + BREAD + "\"]}"))
                .andExpect(jsonPath("$[0].itm8s.length()").value(1))
                .andExpect(jsonPath("$[0].itm8s[0]").value(WASA));
        mvc.perform(get(controls).cookie(owner)).andExpect(jsonPath("$[0].color").value("#0ea5e9"));

        // Wydruk części artykułów pozycji z dostawcą do kontroli w nagłówku.
        mvc.perform(post(base + "/LIQUIDATION/pdf").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"grouping":"BRAND","from":"2026-10-01","to":"2026-10-31",
                                 "groups":["WASA"],"articles":true,"groupArticles":{"WASA":["%s"]},
                                 "controlGroups":["%s"]}""".formatted(WASA, controlId)))
                .andExpect(status().isOk());

        // Podpięty dostawca z listy dostawców: jego gratisy za straty z miesiącem rozliczenia w okresie raportu.
        String supplierId = JsonPath.read(mvc.perform(post("/api/stores/" + storeId + "/suppliers").cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"WASA POLSKA\"}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(put(controls + "/" + controlId).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Wasa Polska\",\"color\":\"#0ea5e9\",\"supplierId\":\"%s\"}"
                                .formatted(supplierId)))
                .andExpect(jsonPath("$[0].supplierId").value(supplierId))
                .andExpect(jsonPath("$[0].supplierName").value("WASA POLSKA"));
        mvc.perform(put(controls + "/" + controlId).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"Wasa Polska\",\"color\":\"#0ea5e9\",\"supplierId\":\"%s\"}"
                                .formatted(UUID.randomUUID())))
                .andExpect(status().isBadRequest());
        // Gratis z września rozliczony ręcznie w październiku, gratis z października bez zmiany miesiąca, gratis za
        // handel się nie liczy.
        String septemberGratis = insertDocument(storeId, importId, "PPP", "PPP01", "2026-09-20 10:00");
        jdbc.update("update documents set sale_value_gross = 40 where id = ?::uuid", septemberGratis);
        String octoberGratis = insertDocument(storeId, importId, "PPP", "PPP02", "2026-10-05 10:00");
        jdbc.update("update documents set sale_value_gross = 25.5 where id = ?::uuid", octoberGratis);
        String tradeGratis = insertDocument(storeId, importId, "PPP", "PPP03", "2026-10-06 10:00");
        jdbc.update("update documents set sale_value_gross = 999 where id = ?::uuid", tradeGratis);
        registerGratis(owner, storeId, septemberGratis, supplierId, "LOSSES", "\"2026-10\"");
        registerGratis(owner, storeId, octoberGratis, supplierId, "LOSSES", "null");
        registerGratis(owner, storeId, tradeGratis, supplierId, "TRADE", "null");
        mvc.perform(get(controls + "/settlements?from=2026-10-01&to=2026-10-31").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.groups[0].groupId").value(controlId))
                .andExpect(jsonPath("$.groups[0].saleValueGross").value(65.5))
                .andExpect(jsonPath("$.groups[0].gratis.length()").value(2))
                .andExpect(jsonPath("$.groups[0].gratis[0].month").value("2026-10"))
                .andExpect(jsonPath("$.groups[0].gratis[?(@.documentNumber == 'PPP01')].manualMonth").value(true));
        mvc.perform(get(controls + "/settlements?from=2026-09-01&to=2026-09-30").cookie(owner))
                .andExpect(jsonPath("$.groups[0].saleValueGross").value(0))
                .andExpect(jsonPath("$.groups[0].gratis.length()").value(0));

        mvc.perform(delete(controls + "/" + controlId).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.length()").value(0));
        mvc.perform(post(controls + "/" + controlId + "/restore").cookie(owner).with(csrf()))
                .andExpect(jsonPath("$[0].itm8s[0]").value(WASA));

        mvc.perform(get(base + "/REPRESENTATION?grouping=NOMENCLATURE&level=SUBFAMILY&" + PERIODS).cookie(owner))
                .andExpect(jsonPath("$.groups[0].code").value("010101"))
                .andExpect(jsonPath("$.total.purchaseValue").value(90));

        // Protokół wyłączony w Ustawieniach sklepu znika z wyboru i nie da się z niego zrobić raportu.
        mvc.perform(put("/api/stores/" + storeId + "/proto-settings").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"hiddenProtocols\":[\"LIQUIDATION\"]}"))
                .andExpect(status().isOk());
        mvc.perform(get(base).cookie(owner))
                .andExpect(jsonPath("$.protocols.length()").value(5))
                .andExpect(jsonPath("$.protocols[0].kind").value("STORE_NEEDS"));
        mvc.perform(get(base + "/LIQUIDATION?grouping=ARTICLE&" + PERIODS).cookie(owner))
                .andExpect(status().isBadRequest());
    }

    private void registerGratis(Cookie owner, String storeId, String documentId, String supplierId, String kind,
            String reportMonth) throws Exception {
        mvc.perform(put("/api/stores/" + storeId + "/documents/ppp/" + documentId + "/gratis").cookie(owner)
                        .with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"supplierId\":\"%s\",\"kind\":\"%s\",\"reportMonth\":%s}"
                                .formatted(supplierId, kind, reportMonth)))
                .andExpect(status().isOk());
    }

    private String insertDocument(String storeId, String importId, String type, String number, String date) {
        return jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, ?, ?, ?::timestamp, 1, 0, 0, ?::uuid, ?::uuid) returning id""",
                String.class, storeId, type, number, date, importId, importId);
    }

    private void insertLine(String documentId, int lineNumber, String itm8, String brand, String nomenclature,
            String quantity, String purchaseValue, String saleValueGross) {
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, name, brand, nomenclature_code, quantity,
                    purchase_value, sale_value_gross, supplier_code, supplier_name)
                values (?::uuid, ?, ?, ?, ?, ?, ?, ?, ?, '501', 'WASA')""",
                documentId, lineNumber, itm8, "ARTYKUL " + itm8, brand, nomenclature, new BigDecimal(quantity),
                new BigDecimal(purchaseValue), new BigDecimal(saleValueGross));
    }

    private String createStore(Cookie owner) throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep protokołów\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
