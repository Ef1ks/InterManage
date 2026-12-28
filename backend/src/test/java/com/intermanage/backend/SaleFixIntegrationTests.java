package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.LocalDate;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.assistant.component.AssistantModel;
import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.StoreTime;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Naprawa kart artykułów z asystenta: co ma być na karcie (jednostka, Przejście na kasy, VAT), blokada bez sprzedaży
 * wymaga potwierdzenia, a jedno „Tak” to jedno makro, którego wynik wraca do rozmowy.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false"
})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
class SaleFixIntegrationTests {

    /** Śledź na wagę z A.Wa i przejściem 2. */
    private static final String HERRING = "0000006745431";
    /** Paczka 200 g zapisana jako sztuka, zablokowana na kasach. */
    private static final String BUTTER = "0000061462142";
    /** Sałatka z lady z kodem 24. */
    private static final String SALAD = "0000061462143";
    private static final String FIX = "$.answer.saleFixProposals[0].fix.";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    JsonMapper json;

    @MockitoBean
    AssistantModel model;

    private Cookie owner;
    private String storeId;

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        storeId = JsonPath.read(mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep napraw\",\"active\":true}"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(), "$.id");
        String imported = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count, report_generated_at)
                values (?::uuid, 'baza.xlsx', 3, 3, 0, 0, 0, localtimestamp) returning id::text""",
                String.class, storeId);
        product(imported, HERRING, "5901752110083", "SLEDZ MATIAS LUZ", "A.Wa", 1, 2, 2, 6, 5);
        product(imported, BUTTER, "5900000000001", "MASLO EXTRA 200G", "szt.", 1, 1, 1, 0, 0);
        product(imported, SALAD, "2412345000004", "SALATKA SLEDZIOWA", "kg", 1, 2, 2, 6, 3);
        when(model.configured()).thenReturn(true);
    }

    @Test
    void weighedArticleGetsKilogramsAndScaleAndOneYesMakesOneMacro() throws Exception {
        multicode(HERRING, "3001752110088", "1");
        multicode(HERRING, "5901752110999", "0.2");
        String reply = propose("{\"code\":\"5901752110083\",\"sold_by\":\"weight\"}", "{\"code\":\"61462143\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.saleFixProposals", hasSize(2)))
                .andExpect(jsonPath(FIX + "weighed").value(true))
                .andExpect(jsonPath(FIX + "currentUnit").value("A.Wa"))
                .andExpect(jsonPath(FIX + "unit").value("kg"))
                .andExpect(jsonPath(FIX + "currentTillCode").value(2))
                .andExpect(jsonPath(FIX + "tillCode").value(2))
                .andExpect(jsonPath(FIX + "tillAllowed", hasSize(1)))
                .andExpect(jsonPath(FIX + "saleType").value(2))
                .andExpect(jsonPath(FIX + "pluMissing").value(true))
                .andExpect(jsonPath(FIX + "vatPercent").value(5))
                .andExpect(jsonPath(FIX + "doubt").doesNotExist())
                // Etykieta z wagi ma już wagę, więc kasa jej nie pyta.
                .andExpect(jsonPath("$.answer.saleFixProposals[1].fix.scaleCode").value("2412345000004"))
                .andExpect(jsonPath("$.answer.saleFixProposals[1].fix.tillCode").value(2))
                .andReturn().getResponse().getContentAsString();

        String items = "[" + ordered(reply, 0) + "," + ordered(reply, 1) + "]";
        String id = JsonPath.read(create(owner, items).andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("WAITING")).andExpect(jsonPath("$.itemCount").value(2))
                .andReturn().getResponse().getContentAsString(), "$.id");
        create(owner, items).andExpect(status().isConflict());
        String macro = macro(id);
        assertThat(macro).contains("txtZ1_CodeITM_TxtBox|^a6745431{Enter}", "lstZ28_Unite_TxtBox|^a2{Tab}",
                "lstZ43_PassageCaisse_TxtBox|^a2{Tab}", "lstZ5_TVA_TxtBox|^a6{Tab}", "WEBLABELS", "WEBTILLS")
                .doesNotContain("lstZ43_PassageCaisse_TxtBox|^a4{Tab}");
        // Po zmianie rodzaju sprzedaży pytanie Mercalys dostaje „Tak”, zanim makro ruszy dalej.
        assertThat(macro).contains("lstZ12_TypeVente_TxtBox|^a2{Tab}\r\n"
                + "WEBDIALOG|Les Mousquetaires|modyfikacja typu|Oui|5000\r\nWEBVALUE|Mercalys|lstZ12_TypeVente_TxtBox");
        // Kasa bierze jednostkę z multikodu: kg na kodzie priorytetowym i na kodzie promocyjnym, nie na stałej paczce.
        assertThat(macro).containsSubsequence("WEBCLICK|Mercalys|lnkZ4_CodeEAN_LnkAviso",
                "WEBIFDBLROW|Mercalys|dgDetail|%PRIO%|", "WEBKEY|Mercalys|lstZ05_Unite_TxtBox|^a2{Tab}",
                "IFDIALOG|Les Mousquetaires|zachowa|Oui|", "WEBIFDBLROW|Mercalys|dgDetail|3001752110088|",
                "WEBKEY|Mercalys|lstZ05_Unite_TxtBox|^a2{Tab}", "WEBLABELS")
                .doesNotContain("dgDetail|5901752110999|");
        assertThat(macro.indexOf("WEBLABELS")).isLessThan(macro.indexOf("WEBTILLS"));
        assertRunnable(macro);

        finish(id, "DONE", "Ustawiono 6745431: jednostka kg, Przejście na kasy 4\\nPominięto 61462143: "
                + "Mercalys nie zapisał zmian na karcie, popraw ją ręcznie");
        mvc.perform(get(assistant("/conversations/" + JsonPath.read(reply, "$.conversation.id"))).cookie(owner))
                .andExpect(jsonPath("$.messages[1].saleFixProposals[0].request.status").value("PARTIAL"))
                .andExpect(jsonPath("$.messages[1].saleFixProposals[0].request.results[0].changes[0]")
                        .value("jednostka kg, Przejście na kasy 4"))
                .andExpect(jsonPath("$.messages[1].saleFixProposals[0].request.results[1].problems", hasSize(1)));
        act(id, "cancel").andExpect(status().isConflict());
        act(id, "retry").andExpect(status().isOk()).andExpect(jsonPath("$.status").value("WAITING"));
        act(id, "cancel").andExpect(jsonPath("$.status").value("CANCELLED"));
        act(id, "restore").andExpect(jsonPath("$.status").value("FAILED"));
        act(id, "retry").andExpect(jsonPath("$.status").value("WAITING"));
        finish(id, "DONE", "Bez zmian 6745431\\nBez zmian 61462143");
        act(id, "retry").andExpect(status().isConflict());
    }

    @Test
    void weighedArticleChangesToPiecesWithUnitNumberReadFromAnotherArticle() throws Exception {
        // Wzór jednostki: masło jest na sztuki w kartotece i w multikodach.
        multicode(BUTTER, "5900000000001", "1");
        jdbc.update("update product_codes set prio = true where store_id = ?::uuid", storeId);
        multicode(HERRING, "3001752110088", "1");
        multicode(HERRING, "5901752110999", "0.2");
        String piece = "{\"code\":\"5901752110083\",\"sold_by\":\"piece\"}";
        String reply = propose(piece).andExpect(jsonPath(FIX + "weighed").value(false))
                .andExpect(jsonPath(FIX + "saleType").value(1)).andExpect(jsonPath(FIX + "tillCode").value(2))
                .andExpect(jsonPath(FIX + "unit").value("szt.")).andExpect(jsonPath(FIX + "doubt").isNotEmpty())
                .andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(create(owner, "[" + ordered(reply, 0) + "]").andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString(), "$.id");
        String macro = macro(id);
        assertThat(macro).containsSubsequence("txtZ1_CodeITM_TxtBox|^a61462142{Enter}",
                "WEBREAD|Mercalys|lstZ28_Unite_TxtBox|SZTKARTA|", "WEBREAD|Mercalys|lstZ05_Unite_TxtBox|SZTKOD|",
                "#STEP|karta 6745431", "lstZ12_TypeVente_TxtBox|^a1{Tab}", "lstZ28_Unite_TxtBox|^a%SZTKARTA%{Tab}",
                "lstZ43_PassageCaisse_TxtBox|^a2{Tab}", "dgDetail|%PRIO%|", "lstZ05_Unite_TxtBox|^a%SZTKOD%{Tab}",
                // Typ PLU 1 także wtedy, gdy jednostka kodu już jest dobra, i tylko na kodzie z numerem PLU.
                "txtZ12_CodePLU_TxtBox|", "lstZ16_TypePLU_TxtBox|^a1{Tab}", "LABEL|kod-jednostka-6745431-prio",
                "txtZ12_CodePLU_TxtBox|", "lstZ16_TypePLU_TxtBox|^a1{Tab}", "btnB4_Valider_LnkBouton",
                "w multikodach, Typ PLU 1", "dgDetail|3001752110088|", "lstZ05_Unite_TxtBox|^a%SZTKOD%{Tab}", "dgDetail|5901752110999|",
                "na szt w multikodach", "WEBLABELS").doesNotContain("lstZ05_Unite_TxtBox|^a2{Tab}",
                        "lstZ16_TypePLU_TxtBox|^a2{Tab}");
        assertRunnable(macro);
        Pattern goodUnit = Pattern.compile(macro.lines().filter(line -> line.contains("lstZ05_Unite_TxtBox|^(?!(?!"))
                .findFirst().orElseThrow().split("\\|")[3].replace("%SZTKOD%", "1"));
        assertThat(List.of("1", "01", "3")).allMatch(value -> goodUnit.matcher(value).find());
        assertThat(List.of("", "2", "10")).noneMatch(value -> goodUnit.matcher(value).find());
        Pattern number = Pattern.compile(macro.lines().filter(line -> line.contains("|SZTKOD|")).findFirst()
                .orElseThrow().split("\\|")[4]);
        assertThat(List.of("1", "01", "5", "20")).allMatch(value -> number.matcher(value).find());
        assertThat(List.of("", "0", "2", "02", "3", "10")).noneMatch(value -> number.matcher(value).find());

        // Gramatura z nazwy: kg z wagą paczki, choć jednostka na karcie już jest dobra; litry zostają litrami.
        rename("SLEDZ MATIAS 200G", "kg");
        reply = propose(piece).andExpect(jsonPath(FIX + "unit").value("kg"))
                .andExpect(jsonPath(FIX + "netContent").value(0.2)).andReturn().getResponse().getContentAsString();
        id = JsonPath.read(create(owner, "[" + ordered(reply, 0) + "]").andReturn().getResponse()
                .getContentAsString(), "$.id");
        assertThat(macro(id)).contains("waga-jest-6745431", "txnZ26_PoidsVolume_TxtBox|^a0,2{Tab}");
        assertRunnable(macro(id));
        rename("SOK LUZ", "L");
        propose(piece).andExpect(jsonPath(FIX + "unit").doesNotExist());
    }

    @Test
    void cashierWeighsOnlyOutsidePluRegions() throws Exception {
        // Rejon 15: wagę daje kod PLU, więc nawet „waży kasjer” zostawia 2.
        propose("{\"code\":\"61462143\",\"till_scale\":true}").andExpect(jsonPath(FIX + "tillCode").value(2));
        jdbc.update("update products set nomenclature = '14 01 01' where store_id = ?::uuid", storeId);
        propose("{\"code\":\"5901752110083\",\"sold_by\":\"weight\"}")
                .andExpect(jsonPath(FIX + "tillCode").value(4));
        propose("{\"code\":\"61462143\"}").andExpect(jsonPath(FIX + "tillCode").value(2));
        propose("{\"code\":\"61462143\",\"till_scale\":true}").andExpect(jsonPath(FIX + "tillCode").value(4));
    }

    @Test
    void counterGoodsWithScaleCodeAreTraditionalAndLooseSweetsKeepTheTillScale() throws Exception {
        // Zły rodzaj sprzedaży (samoobsługa) nie robi z sałatki towaru na sztuki.
        jdbc.update("update products set sale_unit_code = 1, plu = '137' where store_id = ?::uuid", storeId);
        propose("{\"code\":\"61462143\"}").andExpect(jsonPath(FIX + "weighed").value(true))
                .andExpect(jsonPath(FIX + "currentSaleType").value(1)).andExpect(jsonPath(FIX + "saleType").value(2))
                .andExpect(jsonPath(FIX + "tillCode").value(2)).andExpect(jsonPath(FIX + "pluMissing").value(false));
        // Bez PLU na priorytetowym kodzie 24.
        jdbc.update("update products set plu = '' where store_id = ?::uuid", storeId);
        propose("{\"code\":\"61462143\"}").andExpect(jsonPath(FIX + "pluMissing").value(true));

        // Cukierki luz: tradycyjny, ale waży kasa.
        jdbc.update("""
                update products set nomenclature = '34 01 01', unit = 'kg', till_code = 4
                where store_id = ?::uuid and itm8 = ?""", storeId, HERRING);
        propose("{\"code\":\"6745431\"}").andExpect(jsonPath(FIX + "saleType").value(2))
                .andExpect(jsonPath(FIX + "tillCode").value(4)).andExpect(jsonPath(FIX + "pluMissing").value(false));
    }

    @Test
    void blockedArticleNeedsSalesOrConfirmation() throws Exception {
        propose("{\"code\":\"61462142\"}").andExpect(status().isOk())
                .andExpect(jsonPath("$.answer.saleFixProposals", hasSize(0)));
        create(owner, "[{\"code\":\"61462142\"}]").andExpect(status().isConflict());
        // Zlecenie odrzucone nie zostawia śladu.
        assertThat(jdbc.queryForObject("select count(*) from sale_fixes where store_id = ?::uuid", Integer.class,
                storeId)).isZero();

        // Potwierdzona: paczka z gramaturą w nazwie to kg z wagą 0,2 i „podać cenę”; stawka od osoby.
        propose("{\"code\":\"61462142\",\"unblock\":true}").andExpect(jsonPath(FIX + "vatCode").doesNotExist());
        String reply = propose("{\"code\":\"61462142\",\"unblock\":true,\"vat_percent\":5}")
                .andExpect(jsonPath(FIX + "weighed").value(false))
                .andExpect(jsonPath(FIX + "saleType").value(1)).andExpect(jsonPath(FIX + "unit").value("kg"))
                .andExpect(jsonPath(FIX + "netContent").value(0.2)).andExpect(jsonPath(FIX + "tillCode").value(2))
                .andExpect(jsonPath(FIX + "vatCode").value(6)).andReturn().getResponse().getContentAsString();
        String id = JsonPath.read(create(owner, "[" + ordered(reply, 0) + "]").andReturn().getResponse()
                .getContentAsString(), "$.id");
        assertThat(macro(id)).contains("txnZ26_PoidsVolume_TxtBox|^a0,2{Tab}", "lstZ43_PassageCaisse_TxtBox|^a2{Tab}",
                "ustaw mu sztuki ręcznie").doesNotContain("WEBKEY|Mercalys|lstZ05_Unite_TxtBox");

        // Z rotacją i sprzedażą blokada to pomyłka: bez pytania.
        jdbc.update("update products set rotation = 4 where store_id = ?::uuid and itm8 = ?", storeId, BUTTER);
        propose("{\"code\":\"61462142\"}").andExpect(jsonPath("$.answer.saleFixProposals", hasSize(0)));
        sale(BUTTER);
        propose("{\"code\":\"61462142\",\"sold_by\":\"weight\"}").andExpect(jsonPath(FIX + "unblock").value(true))
                .andExpect(jsonPath(FIX + "doubt").isNotEmpty());
    }

    /** „Zablokuj”: na karcie zmienia się tylko Przejście na kasy na 1, a potem zmiany idą na kasy. */
    @Test
    void blockingChangesOnlyTheTillCode() throws Exception {
        propose("{\"code\":\"6745431\",\"block\":true,\"unblock\":true}")
                .andExpect(jsonPath("$.answer.saleFixProposals", hasSize(0)));
        jdbc.update("update products set stock = 5 where store_id = ?::uuid and itm8 = ?", storeId, HERRING);
        // Masło ma VAT 0 i jest już zablokowane: makro tego VAT-u nie rusza i o nic nie pyta.
        String reply = propose("{\"code\":\"6745431\",\"block\":true}", "{\"code\":\"61462142\",\"block\":true}")
                .andExpect(jsonPath("$.answer.saleFixProposals", hasSize(2)))
                .andExpect(jsonPath(FIX + "currentTillCode").value(2)).andExpect(jsonPath(FIX + "tillCode").value(1))
                .andExpect(jsonPath(FIX + "doubt").value(org.hamcrest.Matchers.containsString("stan 5")))
                .andReturn().getResponse().getContentAsString();
        String items = IntStream.range(0, 2).mapToObj(index -> ordered(reply, index))
                .map(item -> item.substring(0, item.length() - 1) + ",\"block\":true}")
                .collect(Collectors.joining(",", "[", "]"));
        String id = JsonPath.read(create(owner, items).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(), "$.id");
        String macro = macro(id);
        assertThat(macro.lines().filter(line -> line.startsWith("WEBKEY") && !line.contains("txtZ1_CodeITM")))
                .containsOnly("WEBKEY|Mercalys|lstZ43_PassageCaisse_TxtBox|^a1{Tab}").hasSize(2);
        assertThat(macro).containsSubsequence("#STEP|karta 6745431", "Ustawiono 6745431: Przejście na kasy 1",
                "#STEP|karta 61462142", "WEBLABELS", "WEBTILLS").doesNotContain("lnkZ4_CodeEAN", "lstZ22_CodeTVA");
        assertRunnable(macro);
        finish(id, "DONE", "Ustawiono 6745431: Przejście na kasy 1\\nBez zmian 61462142");
        mvc.perform(get(assistant("/conversations/" + JsonPath.read(reply, "$.conversation.id"))).cookie(owner))
                .andExpect(jsonPath("$.messages[1].saleFixProposals[0].request.status").value("DONE"));
    }

    @Test
    void fixingCardsNeedsDataEntry() throws Exception {
        String roleId = TestRanks.role(jdbc, "{\"ASSISTANT\":\"VIEW\",\"DATA_ENTRY\":\"VIEW\"}");
        String username = "sf" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class, username,
                passwordEncoder.encode("haslo-pracownika"), roleId);
        TestRanks.join(jdbc, userId, storeId);
        create(login(username, "haslo-pracownika"), "[{\"code\":\"6745431\"}]").andExpect(status().isForbidden());
        create(owner, "[{\"code\":\"999\"}]").andExpect(status().isNotFound());
    }

    /** Każdy przeskok ma jedną etykietę, a kreska nie rozcina wyrażeń. */
    private static void assertRunnable(String macro) {
        List<String> lines = Arrays.asList(macro.split("\r\n"));
        List<String> labels = lines.stream().filter(line -> line.startsWith("LABEL|")).map(line -> line.substring(6))
                .toList();
        assertThat(labels).doesNotHaveDuplicates();
        Pattern jump = Pattern.compile(
                "^(?:WEBIFVALUE\\|[^|]+\\|[^|]+\\|[^|]+\\|([^|]+)\\|\\d+"
                        + "|WEBIFDBLROW\\|[^|]+\\|[^|]+\\|[^|]+\\|([^|]+)\\|\\d+"
                        + "|WEBIFSEEN\\|[^|]+\\|[^|]+\\|([^|]+)\\|\\d+(?:\\|[^|]+)?)$");
        Set<String> targets = lines.stream().filter(line -> line.startsWith("WEBIF")).map(line -> {
            Matcher matcher = jump.matcher(line);
            assertThat(matcher.matches()).as(line).isTrue();
            return matcher.group(1) != null ? matcher.group(1)
                    : matcher.group(2) != null ? matcher.group(2) : matcher.group(3);
        }).collect(Collectors.toSet());
        assertThat(labels).containsAll(targets);
        lines.stream().filter(line -> line.startsWith("WEBIFVALUE")).map(line -> line.split("\\|")[3])
                .forEach(Pattern::compile);
    }

    private ResultActions propose(String... items) throws Exception {
        when(model.generate(any())).thenReturn(response("""
                {"role":"model","parts":[{"functionCall":{"name":"propose_sale_fix","args":{"items":[%s]}}}]}"""
                .formatted(String.join(",", items))),
                response("{\"role\":\"model\",\"parts\":[{\"text\":\"Sprawdź propozycję.\"}]}"));
        return mvc.perform(post(assistant("/ask")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"question\":\"Czyta mi się na szt zamiast kg\"}"));
    }

    private static String ordered(String reply, int index) {
        String proposal = "$.answer.saleFixProposals[" + index + "]";
        Integer vat = JsonPath.read(reply, proposal + ".fix.vatPercent");
        return "{\"proposalId\":\"" + JsonPath.read(reply, proposal + ".id") + "\",\"code\":\""
                + JsonPath.read(reply, proposal + ".fix.itm8") + "\",\"weighed\":"
                + JsonPath.read(reply, proposal + ".fix.weighed") + ",\"vatPercent\":" + vat + ",\"unblock\":"
                + JsonPath.read(reply, proposal + ".fix.unblock") + "}";
    }

    private ResultActions create(Cookie who, String items) throws Exception {
        return mvc.perform(post("/api/stores/" + storeId + "/sale-fixes").cookie(who).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"items\":" + items + "}"));
    }

    private ResultActions act(String id, String action) throws Exception {
        return mvc.perform(post("/api/stores/" + storeId + "/sale-fixes/" + id + "/" + action).cookie(owner)
                .with(csrf()));
    }

    private String macro(String id) {
        return jdbc.queryForObject("""
                select j.macro from agent_macro_jobs j join sale_fixes f on f.macro_job_id = j.id
                where f.id = ?::uuid""", String.class, id);
    }

    private void finish(String id, String result, String message) {
        jdbc.update("""
                update agent_macro_jobs set status = ?, finished_at = now(), result_message = ?
                where id = (select macro_job_id from sale_fixes where id = ?::uuid)""", result,
                message.replace("\\n", "\n"), id);
    }

    private void product(String imported, String itm8, String ean, String name, String unit, int netContent,
            int saleUnit, int till, int vat, int rotation) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, vat_code, unit, net_content,
                    sale_unit_code, till_code, rotation, purchase_price, sale_price, active, first_seen_import_id,
                    last_seen_import_id)
                values (?::uuid, ?, ?, ?, '15 75 01', ?, ?, ?, ?, ?, ?, 7, 19.99, true, ?::uuid, ?::uuid)""",
                storeId, itm8, ean, name, vat, unit, netContent, saleUnit, till, rotation, imported, imported);
    }

    private void rename(String name, String unit) {
        jdbc.update("update products set name = ?, unit = ? where store_id = ?::uuid and itm8 = ?", name, unit, storeId,
                HERRING);
    }

    private void multicode(String itm8, String ean, String pack) {
        String imported = jdbc.queryForObject("""
                insert into product_code_imports (store_id, file_name, total_rows)
                values (?::uuid, 'multikody.xlsx', 1) returning id::text""", String.class, storeId);
        jdbc.update("""
                insert into product_codes (store_id, itm8, ean, prio, sale_unit, sale_pack, first_import_id,
                    last_import_id)
                values (?::uuid, ?, ?, false, 'Szt', ?::numeric, ?::uuid, ?::uuid)""", storeId, itm8, ean, pack,
                imported, imported);
    }

    private void sale(String itm8) {
        LocalDate day = LocalDate.now(StoreTime.ZONE).minusDays(3);
        String imported = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, period_from, period_to, total_rows, created_count,
                    existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', ?, ?, 1, 1, 0, 0) returning id::text""", String.class, storeId, day,
                day);
        jdbc.update("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, margin_percent, import_id)
                values (?::uuid, ?, ?, '5900000000001', 2, 10, 20, 1, 9, 45, ?::uuid)""", storeId, day, itm8, imported);
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private JsonNode response(String content) {
        return json.readTree("{\"candidates\":[{\"content\":" + content + "}]}");
    }

    private String assistant(String path) {
        return "/api/stores/" + storeId + "/assistant" + path;
    }
}
