package com.intermanage.backend;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.common.component.XlsxWriter;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Receptury garmażu: wgranie arkusza "PROPORCJE ASORTYMENT", ponowne wgranie bez dublowania, przypięcie nazwy do
 * artykułu działające w każdym wyrobie, zmiana przypięcia z cofnięciem, zmiana składu, cofnięcie wgrania, uprawnienia.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class DeliRecipeIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    XlsxWriter xlsxWriter;

    private Cookie owner;
    private String storeId;

    @BeforeEach
    void setUp() throws Exception {
        owner = login();
        storeId = createStore();
    }

    @Test
    void importedRecipesLinkByNameEverywhere() throws Exception {
        mvc.perform(multipart(url("/import")).file(sheet()).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(2))
                .andExpect(jsonPath("$.itemCount").value(5))
                .andExpect(jsonPath("$.anomalyRecipes").value(1))
                .andExpect(jsonPath("$.warnings.length()").value(2));
        String second = mvc.perform(multipart(url("/import")).file(sheet()).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.created").value(0))
                .andExpect(jsonPath("$.skipped").value(2))
                .andReturn().getResponse().getContentAsString();
        assert JsonPath.<List<String>>read(second, "$.recipeIds").isEmpty();

        String list = mvc.perform(get(url("")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].name").value("KIEŁBASA ŚLĄSKA"))
                .andExpect(jsonPath("$[0].batchYield").value(95.0))
                .andExpect(jsonPath("$[0].unlinkedItemCount").value(3))
                .andExpect(jsonPath("$[0].anomalyCount").value(1))
                .andExpect(jsonPath("$[1].anomalyCount").value(0))
                .andExpect(jsonPath("$[1].name").value("SZYNKA WĘDZONA"))
                .andExpect(jsonPath("$[1].chamberTemperature").value(85.0))
                .andExpect(jsonPath("$[1].coreTemperature").value(72.1))
                .andExpect(jsonPath("$[1].trialDays").value(5))
                .andExpect(jsonPath("$[1].article").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String sausage = JsonPath.read(list, "$[0].id");
        String ham = JsonPath.read(list, "$[1].id");

        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 2, 2, 0, 0, 0) returning id""", String.class, storeId);
        product(productImport, "0000000003001", "2400001000000", "MIESO WIEPRZOWE KL II");
        product(productImport, "0000000003002", "2400002000000", "LOPATKA WIEPRZOWA");
        product(productImport, "0000000003003", "2400003000000", "SZYNKA WEDZONA LUZ");

        // Nazwa przypięta raz (bez względu na wielkość liter i polskie znaki) jest przypięta w obu wyrobach.
        String meat = send(put(url("/links")), "{\"name\":\"mięso wieprzowe\",\"itm8\":\"3001\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.article.itm8").value("0000000003001"))
                .andExpect(jsonPath("$.previousLinkId").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String meatLink = JsonPath.read(meat, "$.article.linkId");
        mvc.perform(get(url("")).cookie(owner))
                .andExpect(jsonPath("$[0].unlinkedItemCount").value(2))
                .andExpect(jsonPath("$[1].unlinkedItemCount").value(1));
        mvc.perform(get(url("/ingredients")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[?(@.nameKey == 'MIESO WIEPRZOWE')].recipeCount").value(2))
                .andExpect(jsonPath("$[?(@.nameKey == 'MIESO WIEPRZOWE')].article.name").value("MIESO WIEPRZOWE KL II"));

        // Zmiana przypięcia oddaje poprzednie do "Cofnij".
        send(put(url("/links")), "{\"name\":\"MIĘSO WIEPRZOWE\",\"itm8\":\"0000000003002\"}")
                .andExpect(jsonPath("$.article.name").value("LOPATKA WIEPRZOWA"))
                .andExpect(jsonPath("$.previousLinkId").value(meatLink));
        send(post(url("/links/" + meatLink + "/restore")), "{}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("MIESO WIEPRZOWE KL II"));
        mvc.perform(get(url("/" + ham)).cookie(owner))
                .andExpect(jsonPath("$.items[0].article.name").value("MIESO WIEPRZOWE KL II"));

        send(put(url("/links")), "{\"name\":\"SZYNKA WĘDZONA\",\"itm8\":\"3003\"}").andExpect(status().isOk());
        mvc.perform(get(url("/" + ham)).cookie(owner))
                .andExpect(jsonPath("$.article.itm8").value("0000000003003"))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].name").value("PEKLOSÓL"))
                .andExpect(jsonPath("$.items[1].quantity").value(2.4))
                .andExpect(jsonPath("$.items[1].anomaly").doesNotExist());
        mvc.perform(get(url("/" + sausage)).cookie(owner))
                .andExpect(jsonPath("$.items[1].name").value("PEKLOSÓL"))
                .andExpect(jsonPath("$.items[1].anomaly").value("Więcej niż cała partia: 220 kg na 95 kg gotowego"));

        // Zmiana składu: nowa lista zastępuje dotychczasową.
        send(put(url("/" + sausage)), """
                {"name":"KIEŁBASA ŚLĄSKA","batchYield":95,"chamberTemperature":78,"coreTemperature":71.2,
                 "mercalysFactor":1.05,"trialDays":3,"items":[
                  {"name":"MIĘSO WIEPRZOWE","quantity":80,"unit":"kg"},
                  {"name":"PIEPRZ","quantity":0.6,"unit":"kg"},
                  {"name":"CZOSNEK","quantity":200,"unit":"g"}]}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items.length()").value(3))
                .andExpect(jsonPath("$.items[1].quantity").value(0.6))
                .andExpect(jsonPath("$.items[2].unit").value("g"))
                .andExpect(jsonPath("$.items[2].anomaly").doesNotExist());

        // Nowy wyrób ręcznie; ta sama nazwa drugi raz to 409.
        String recipeJson = """
                {"name":"PASZTET","batchYield":10,"items":[{"name":"WĄTRÓBKA","quantity":5,"unit":"kg"}]}""";
        send(post(url("")), recipeJson).andExpect(status().isCreated());
        send(post(url("")), recipeJson).andExpect(status().isConflict());

        // Usunięcie z przywróceniem i cofnięcie wgrania.
        mvc.perform(delete(url("/" + ham)).cookie(owner).with(csrf())).andExpect(status().isNoContent());
        send(post(url("/" + ham + "/restore")), "{}").andExpect(status().isOk());
        send(post(url("/import/undo")), "{\"ids\":[\"" + ham + "\",\"" + sausage + "\"]}")
                .andExpect(status().isNoContent());
        mvc.perform(get(url("")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("PASZTET"));

        Cookie viewer = employee();
        mvc.perform(get(url("")).cookie(viewer)).andExpect(status().isOk());
        mvc.perform(put(url("/links")).cookie(viewer).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\":\"WĄTRÓBKA\",\"itm8\":\"3001\"}"))
                .andExpect(status().isForbidden());
    }

    @Test
    void sheetWithoutRecipesIsRejected() throws Exception {
        MockMultipartFile file = new MockMultipartFile("file", "E-haccp.xlsm", "application/octet-stream",
                xlsxWriter.write("INNY", List.of(new XlsxWriter.Column("A", 10)), List.of()));
        mvc.perform(multipart(url("/import")).file(file).cookie(owner).with(csrf()))
                .andExpect(status().isBadRequest());
    }

    @Test
    void recipeWithLinkedProductKeepsItsCalculationWithLabor() throws Exception {
        String finished = pricedProduct("0000000004001", "BALERON WEDZONY", "240101", "kg", "15");
        pricedProduct("0000000004002", "MIESO WIEPRZOWE KL I", "240102", "kg", "20");
        pricedProduct("0000000004003", "CZOSNEK", "140101", "kg", "30");

        String created = send(post(url("")), """
                {"name":"BALERON","batchYield":10,"vatRate":5,"laborMinutes":120,"laborRate":30,"items":[
                  {"name":"MIĘSO","quantity":12,"unit":"kg"},
                  {"name":"CZOSNEK","quantity":200,"unit":"g"},
                  {"name":"SÓL","quantity":0.3,"unit":"kg"}]}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.laborMinutes").value(120))
                .andExpect(jsonPath("$.calculation").doesNotExist())
                .andReturn().getResponse().getContentAsString();
        String recipeId = JsonPath.read(created, "$.id");

        // Przypięcie nazw zakłada i uzupełnia kalkulację receptury; składnik bez artykułu do kosztu nie wchodzi.
        send(put(url("/links")), "{\"name\":\"BALERON\",\"itm8\":\"4001\"}").andExpect(status().isOk());
        send(put(url("/links")), "{\"name\":\"MIĘSO\",\"itm8\":\"4002\"}").andExpect(status().isOk());
        send(put(url("/links")), "{\"name\":\"CZOSNEK\",\"itm8\":\"4003\"}").andExpect(status().isOk());

        // 12 kg × 20 + 0,2 kg × 30 + 2 h × 30 = 306 zł na 10 kg: 30,60 zł/kg, cena z 60% marży od brutto przy VAT 5% = 86,84 -> 86,99.
        String recipe = mvc.perform(get(url("/" + recipeId)).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.items[0].price.unitCost").value(20.0))
                .andExpect(jsonPath("$.items[2].price").doesNotExist())
                .andExpect(jsonPath("$.calculation.costPerKg").value(30.6))
                .andExpect(jsonPath("$.calculation.laborCost").value(60.0))
                .andExpect(jsonPath("$.calculation.salePrice").value(86.99))
                .andExpect(jsonPath("$.calculation.recipeId").value(recipeId))
                .andReturn().getResponse().getContentAsString();
        String calculationId = JsonPath.read(recipe, "$.calculation.id");

        String calculations = "/api/stores/" + storeId + "/price-calculations";
        mvc.perform(get(calculations + "/" + calculationId).cookie(owner))
                .andExpect(jsonPath("$.product.productId").value(finished))
                .andExpect(jsonPath("$.mode").value("PER_BATCH"))
                .andExpect(jsonPath("$.items.length()").value(2))
                .andExpect(jsonPath("$.items[1].quantity").value(0.2));
        // Receptury wędzarni mają swoje kalkulacje, receptury kuchni ich nie pokazują.
        mvc.perform(get(calculations + "?scope=SMOKEHOUSE").cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].recipeId").value(recipeId));
        mvc.perform(get(calculations).cookie(owner)).andExpect(jsonPath("$.length()").value(0));
        mvc.perform(get(calculations + "/export/xlsx?scope=SMOKEHOUSE").cookie(owner))
                .andExpect(status().isOk());
        // Uprawnienie rzeźni wystarcza do receptur wędzarni, ale nie do kuchni.
        Cookie butcher = employee();
        mvc.perform(get(calculations + "?scope=SMOKEHOUSE").cookie(butcher)).andExpect(status().isOk());
        mvc.perform(get(calculations).cookie(butcher)).andExpect(status().isForbidden());
        // Kalkulację z receptury zmienia się tylko w recepturze.
        send(put(calculations + "/" + calculationId), """
                {"productId":"%s","mode":"PER_KG","vatRate":5,"items":[]}""".formatted(finished))
                .andExpect(status().isConflict());
        mvc.perform(delete(calculations + "/" + calculationId).cookie(owner).with(csrf()))
                .andExpect(status().isConflict());

        // Usunięta receptura zabiera kalkulację, przywrócona ją oddaje.
        mvc.perform(delete(url("/" + recipeId)).cookie(owner).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(calculations).cookie(owner)).andExpect(jsonPath("$.length()").value(0));
        send(post(url("/" + recipeId + "/restore")), "{}")
                .andExpect(jsonPath("$.calculation.id").value(calculationId));
    }

    private String pricedProduct(String itm8, String name, String nomenclature, String unit, String price) {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, storeId);
        return jdbc.queryForObject("""
                insert into products (store_id, itm8, ean, name, nomenclature, unit, net_content, purchase_price,
                    sale_price, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?, ?, 1, ?, 49.99, true, ?::uuid, ?::uuid) returning id""",
                String.class, storeId, itm8, "59" + itm8.substring(2), name, nomenclature, unit,
                new java.math.BigDecimal(price), productImport, productImport);
    }

    private MockMultipartFile sheet() {
        List<XlsxWriter.Column> columns = Arrays.asList("", "", "", "", "PARAMETRY", "SZYNKA WĘDZONA",
                "KIEŁBASA ŚLĄSKA", "").stream().map(header -> new XlsxWriter.Column(header, 10)).toList();
        List<List<Object>> rows = List.of(
                Arrays.asList(null, null, null, null, null, 1, 2, null),
                Arrays.asList(null, null, null, null, "temperatura komory", 85, 78, null),
                Arrays.asList(null, null, null, null, "tepmeratura batonu", 72.1, 71.2, null),
                Arrays.asList(null, null, null, null, "ilosc gotowego produktu (kg)", 100, 95, null),
                Arrays.asList(null, null, null, null, "Wspolczynnik jak marcalys", 1, 1.05, null),
                Arrays.asList(null, null, "SUROWIEC I DODATKI", null, "DATA Z PROBY", 5, 3, null),
                Arrays.asList(null, null, "MIĘSO WIEPRZOWE", "17.11.2026 /5", null, 100, 80, null),
                Arrays.asList(null, null, null, null, null, 0.5, null, null),
                Arrays.asList(null, null, "PEKLOSÓL", "kg", null, 2.4, 220, null),
                Arrays.asList(null, null, "PIEPRZ", "kg", null, null, 0.5, 3));
        return new MockMultipartFile("file", "E-haccp.xlsm", "application/octet-stream",
                xlsxWriter.write("PROPORCJE ASORTYMENT", columns, rows));
    }

    private void product(String productImport, String itm8, String ean, String name) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, true, ?::uuid, ?::uuid)""",
                storeId, itm8, ean, name, productImport, productImport);
    }

    private ResultActions send(MockHttpServletRequestBuilder request, String json) throws Exception {
        return mvc.perform(request.cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    private String url(String path) {
        return "/api/stores/" + storeId + "/deli-recipes" + path;
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = send(post("/api/settings/stores"),
                "{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}")
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }

    private Cookie employee() throws Exception {
        String roleId = TestRanks.role(jdbc, "{\"BUTCHER_PRODUCTION\":\"VIEW\"}");
        String username = "rg" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class,
                username, passwordEncoder.encode("haslo-pracownika"), roleId);
        TestRanks.join(jdbc, userId, storeId);
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"haslo-pracownika\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }

    private Cookie login() throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
