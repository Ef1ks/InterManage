package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.not;
import static org.hamcrest.Matchers.nullValue;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.argThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.produceorder.component.ProduceCalendarModel;
import com.intermanage.backend.produceorder.component.ProduceCalendarModel.KindSales;
import com.intermanage.backend.produceorder.component.ProduceCalendarModel.Season;
import com.intermanage.backend.produceorder.component.ProduceSeason;
import com.intermanage.backend.produceorder.entity.ProduceCategory;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Zamówienie warzyw: kalendarz z nazw wszystkich sklepów (model podstawiony), opakowania jednego rodzaju liczone razem w
 * kilogramach, straty obniżające zamówienie, stany tylko po włączeniu w ustawieniach.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class ProduceOrderIntegrationTests {

    private static final String SMALL = "0000000000801";
    private static final String LARGE = "0000000000802";
    private static final String CARROT = "0000000000803";
    private static final String POT = "0000000000804";
    private static final String BUNCH = "0000000000805";
    private static final List<Integer> ALL_YEAR = Collections.nCopies(12, 100);
    private static final String BLUEBERRY = "$.items[?(@.name == 'Borówka')]";

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @MockitoBean
    ProduceCalendarModel model;

    private Cookie owner;
    private String store;
    private String neighbour;
    /** Ostatni dzień sprzedaży; dni po nim są z dala od świąt, żeby sklep był otwarty. */
    private final LocalDate last = quietDay();

    private static LocalDate quietDay() {
        LocalDate day = LocalDate.now().minusDays(2);
        while (Stream.iterate(day, next -> next.plusDays(1)).limit(6).anyMatch(ProduceSeason::isHolidaySeason)
                || Stream.iterate(day, next -> next.plusDays(1)).limit(6).anyMatch(next ->
                        com.intermanage.backend.staff.component.ScheduleCalendar.isClosed(next))) {
            day = day.minusDays(1);
        }
        return day;
    }

    @BeforeEach
    void setUp() throws Exception {
        owner = mvc.perform(post("/api/auth/login").with(csrf()).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"wlasciciel\",\"password\":\"haslo-wlasciciela\"}"))
                .andExpect(status().isOk()).andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
        jdbc.update("delete from produce_leaflet_lines");
        jdbc.update("delete from produce_leaflet_forms");
        jdbc.update("delete from produce_kind_names");
        jdbc.update("delete from produce_kinds");
        jdbc.update("update stores set active = false");
        store = createStore();
        neighbour = createStore();

        when(model.available()).thenReturn(true);
        when(model.kinds(anyList())).thenReturn(List.of("Borówka", "Marchew", "Malina"));
        when(model.assign(anyList(), anyList())).thenAnswer(call -> call.<List<String>>getArgument(0).stream()
                .map(name -> name.startsWith("BOR") || name.startsWith("Bor") ? "Borówka" : name.startsWith("MARCHEW") ? "Marchew" : "")
                .toList());
        when(model.seasons(anyList())).thenAnswer(call -> call.<List<KindSales>>getArgument(0).stream()
                .map(KindSales::name).map(name -> new Season(name.equals("Marchew") ? ProduceCategory.VEGETABLE : ProduceCategory.FRUIT,
                        true, ALL_YEAR, "IIIIIPPPIIII", 5, "Uwaga do " + name)).toList());

        stock(store);
        stock(neighbour);
    }

    /** Borówka 8 × 125 g i 4 × 250 g dziennie = 2 kg, marchew na wagę 5,5 kg; doniczka to nie warzywo. */
    private void stock(String storeId) {
        String products = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'BAZA.xlsx', current_date + time '06:30', 1, 1, 0, 0, 0) returning id""",
                String.class, storeId);
        String imported = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', now(), current_date - 60, current_date, 1, 1, 0, 0) returning id""",
                String.class, storeId);
        product(storeId, products, SMALL, "BOROWKA 125G");
        product(storeId, products, LARGE, "Borówka 250G PERU");
        product(storeId, products, CARROT, "MARCHEW LUZ");
        product(storeId, products, POT, "DONICZKA BAZYLIA");
        for (int day = 0; day < 60; day++) {
            sale(storeId, imported, last.minusDays(day), SMALL, "8");
            sale(storeId, imported, last.minusDays(day), LARGE, "4");
            sale(storeId, imported, last.minusDays(day), CARROT, "5.5");
        }
    }

    private void product(String storeId, String imported, String itm8, String name) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, stock, purchase_price, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, '14 01 01', 400, 1, true, ?::uuid, ?::uuid)""",
                storeId, itm8, "590000000" + itm8.substring(9), name, imported, imported);
    }

    private void sale(String storeId, String imported, LocalDate day, String itm8, String quantity) {
        jdbc.update("""
                insert into sales (store_id, sale_date, itm8, ean, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?::uuid, ?, ?, ?, ?::numeric, 10, 21, 1, 10, ?::uuid)""",
                storeId, day, itm8, itm8, quantity, imported);
    }

    private void loss(LocalDate day, String itm8, String quantity) {
        issue("PL", day, itm8, quantity, "-50");
    }

    /** Jak w raporcie ze sklepu: ilość dodatnia, wartość ujemna. */
    private void issue(String type, LocalDate day, String itm8, String quantity, String value) {
        String imported = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'PL.xlsx', 1, 1, 1, 0, 0) returning id""", String.class, store);
        String document = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, ?, ?, ?::timestamp, 1, ?::numeric, 0, ?::uuid, ?::uuid) returning id""",
                String.class, store, type, type + day + itm8, day.toString(), value, imported, imported);
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, quantity, purchase_value)
                values (?::uuid, 1, ?, ?::numeric, ?::numeric)""", document, itm8, quantity, value);
    }

    @Test
    void calendarGroupsWholeRangeOnce() throws Exception {
        mvc.perform(calendar()).andExpect(jsonPath("$.newNames").value(4)).andExpect(jsonPath("$.kinds", hasSize(0)));
        mvc.perform(proposal()).andExpect(jsonPath("$.calendarReady").value(false));
        build();
        mvc.perform(calendar())
                .andExpect(jsonPath("$.run.status").value("DONE"))
                .andExpect(jsonPath("$.newNames").value(0))
                .andExpect(jsonPath("$.undescribed").value(0))
                .andExpect(jsonPath("$.kinds[*].name", contains("Borówka", "Malina", "Marchew")))
                .andExpect(jsonPath("$.kinds[0].articles[*].name", hasSize(2)))
                .andExpect(jsonPath("$.notProduce[*].name", contains("DONICZKA BAZYLIA")));
    }

    @Test
    void packSizesCountTogetherInKilograms() throws Exception {
        build();
        mvc.perform(proposal())
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.stockUsed").value(false))
                .andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.missing[*].name", contains("Malina")))
                // 2 dni po 2 kg.
                .andExpect(jsonPath(BLUEBERRY + ".kilograms", contains(true)))
                .andExpect(jsonPath(BLUEBERRY + ".quantity", contains(4.0)))
                .andExpect(jsonPath(BLUEBERRY + ".articles[0].quantity", contains(16)))
                .andExpect(jsonPath(BLUEBERRY + ".articles[1].quantity", contains(8)))
                .andExpect(jsonPath("$.items[?(@.name == 'Marchew')].quantity", contains(11)));
    }

    /** Sąsiad ma marchew w pęczkach, my na wagę: drugi wiersz zamówiłby marchew dwa razy. */
    @Test
    void otherUnitFromNeighbourIsNotProposedTwice() throws Exception {
        String imported = jdbc.queryForObject("select id from product_imports where store_id = ?::uuid limit 1",
                String.class, neighbour);
        String saleImport = jdbc.queryForObject("select id from sales_imports where store_id = ?::uuid limit 1",
                String.class, neighbour);
        product(neighbour, imported, BUNCH, "MARCHEW PECZEK");
        for (int day = 0; day < 60; day++) {
            sale(neighbour, saleImport, last.minusDays(day), BUNCH, "6");
        }
        build();
        mvc.perform(proposal()).andExpect(jsonPath("$.items", hasSize(2)))
                .andExpect(jsonPath("$.items[?(@.name == 'Marchew')].kilograms", contains(true)));
    }

    /** Model dostaje kształt roku tylko z pełnych lat, a tu jest 60 dni sprzedaży. */
    @Test
    void partOfYearIsNotSentAsSeason() throws Exception {
        build();
        verify(model).seasons(argThat(kinds -> kinds.stream().allMatch(kind -> kind.monthSales() == null)));
    }

    @Test
    void highLossesLowerTheOrderOfWholeKind() throws Exception {
        build();
        // 112 kg sprzedaży z 56 dni i 28 kg strat = 20%, więc zamówienie mniejsze o 7,5%.
        loss(last.minusDays(58), POT, "1");
        loss(last.minusDays(3), SMALL, "224");
        mvc.perform(proposal())
                .andExpect(jsonPath(BLUEBERRY + ".lossPercent", contains(20.0)))
                .andExpect(jsonPath(BLUEBERRY + ".flags[*]", hasItem("HIGH_LOSS")))
                .andExpect(jsonPath(BLUEBERRY + ".quantity", contains(3.7)))
                .andExpect(jsonPath("$.departmentLoss").value(50.0))
                .andExpect(jsonPath("$.items[?(@.name == 'Marchew')].flags[*]", not(hasItem("HIGH_LOSS"))));
    }

    /** Protokoły dopiero od 10 dni: procent strat liczy się od sprzedaży z tych dni, nie z całego okna. */
    @Test
    void lossesCountFromFirstProtocol() throws Exception {
        build();
        mvc.perform(proposal()).andExpect(jsonPath("$.lossDays").value(0))
                .andExpect(jsonPath("$.departmentLossPercent").isEmpty());
        // 5 kg strat przy 20 kg sprzedaży.
        loss(last.minusDays(9), SMALL, "40");
        mvc.perform(proposal()).andExpect(jsonPath("$.lossDays").value(10))
                .andExpect(jsonPath(BLUEBERRY + ".lossPercent", contains(20.0)));
    }

    /** Kuchnia bierze borówkę codziennie na „reklamę” i zamawia ją sama: pokazujemy ile, ale nie doliczamy drugi raz. */
    @Test
    void ownUseIsShownButNotOrdered() throws Exception {
        build();
        for (int day = 0; day < 56; day++) {
            issue("RWREK", last.minusDays(day), SMALL, "4", "-6");
        }
        mvc.perform(proposal())
                .andExpect(jsonPath(BLUEBERRY + ".forecast", contains(4.0)))
                .andExpect(jsonPath(BLUEBERRY + ".ownUse", contains(1.0)))
                .andExpect(jsonPath(BLUEBERRY + ".lossPercent", contains(nullValue())))
                .andExpect(jsonPath(BLUEBERRY + ".quantity", contains(4.0)));
    }

    /** 9405 wpisane zamiast 9, cofnięte miesiąc później: ani pomyłka, ani cofnięcie nie liczą się do strat. */
    @Test
    void typoInProtocolIsIgnored() throws Exception {
        build();
        issue("PL", last.minusDays(20), SMALL, "9405", "-47025");
        issue("PL", last.minusDays(2), SMALL, "9405", "47025");
        loss(last.minusDays(55), POT, "1");
        loss(last.minusDays(3), SMALL, "224");
        mvc.perform(proposal())
                .andExpect(jsonPath(BLUEBERRY + ".lossPercent", contains(20.0)))
                .andExpect(jsonPath("$.departmentLoss").value(50.0));
    }

    /** Kod usunięty z kartoteki zostawia sprzedaż w prognozie; sprzedaż innego towaru spod tego samego kodu nie. */
    @Test
    void removedArticleKeepsItsSales() throws Exception {
        build();
        jdbc.update("""
                insert into article_epochs (store_id, itm8, until_day, next_from, eans, name)
                values (?::uuid, ?, ?, null, array[ltrim(?, '0')], 'BOROWKA 125G')""", store, SMALL, last, SMALL);
        mvc.perform(proposal()).andExpect(jsonPath(BLUEBERRY + ".quantity", contains(4.0)));
        jdbc.update("update article_epochs set next_from = ? where itm8 = ?", last.plusDays(1), SMALL);
        mvc.perform(proposal()).andExpect(jsonPath(BLUEBERRY + ".quantity", contains(2.0)));
    }

    /** Sklep założył marchwi lokalny ITM8 z tym samym EAN-em: to dalej jeden towar, nie dwa wiersze z podzieloną sprzedażą. */
    @Test
    void newCodeWithSameEanIsOneArticle() throws Exception {
        String newCarrot = "0000000000806";
        String imported = jdbc.queryForObject("select id from product_imports where store_id = ?::uuid limit 1",
                String.class, store);
        String saleImport = jdbc.queryForObject("select id from sales_imports where store_id = ?::uuid limit 1",
                String.class, store);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, nomenclature, stock, purchase_price, active,
                    first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, '05900000000803', 'MARCHEW LUZ KL1', '14 01 01', 30, 1, true, ?::uuid, ?::uuid)""",
                store, newCarrot, imported, imported);
        jdbc.update("update products set active = false, stock = null where store_id = ?::uuid and itm8 = ?", store,
                CARROT);
        sale(store, saleImport, last.minusDays(1), newCarrot, "0.5");
        sale(store, saleImport, last, newCarrot, "0.5");
        loss(last.minusDays(5), CARROT, "2");
        build();
        String carrot = "$.items[?(@.name == 'Marchew')]";
        mvc.perform(proposal())
                .andExpect(jsonPath(carrot + ".articles[*]", hasSize(1)))
                .andExpect(jsonPath(carrot + ".articles[0].itm8", contains(newCarrot)))
                .andExpect(jsonPath(carrot + ".articles[0].share", contains(100.0)))
                .andExpect(jsonPath(carrot + ".articles[0].stock", contains(30.0)))
                .andExpect(jsonPath(carrot + ".articles[0].lastSale", contains(last.toString())))
                .andExpect(jsonPath(carrot + ".articles[0].lossQuantity", contains(2.0)));
    }

    /** Zapowiedź z formularza IMC działa, zanim ktokolwiek wgra gazetkę; artykuł poznajemy po nazwie, nie po kodzie. */
    @Test
    void announcedLeafletRaisesForecast() throws Exception {
        build();
        String form = jdbc.queryForObject("""
                insert into produce_leaflet_forms (id, source_key, portal_number, title, valid_from, valid_to, deliveries,
                    first_seen_at, last_seen_at, read_at)
                values (gen_random_uuid(), ?, 4039, 'GAZETKA', ?, ?, array[?::date], now(), now(), now())
                returning id""", String.class, "4039-" + ThreadLocalRandom.current().nextInt(1, 1_000_000_000),
                last.plusDays(2), last.plusDays(5), last.plusDays(1));
        String line = jdbc.queryForObject("""
                insert into produce_leaflet_lines (id, form_id, line_no, code, name, sale_price, card_price, kind_id,
                    name_keys)
                select gen_random_uuid(), ?::uuid, 1, '1108515', 'BORÓWKA SHAKER 125G', 2.49, 1.31, k.id,
                    array[n.name_key]
                from produce_kinds k join produce_kind_names n on n.kind_id = k.id and n.sample_name = 'BOROWKA 125G'
                returning id""", String.class, form);
        // 2 dni po 2 kg; połowa rodzaju z kartą o połowę tańsza (1,31 zamiast 2,63 zł), więc schodzi 2,1 raza lepiej.
        mvc.perform(proposal())
                .andExpect(jsonPath(BLUEBERRY + ".quantity", contains(6.2)))
                .andExpect(jsonPath(BLUEBERRY + ".flags[*]", hasItem("PROMOTION")))
                .andExpect(jsonPath(BLUEBERRY + ".promotions[0].cardPrice", contains(1.31)))
                .andExpect(jsonPath(BLUEBERRY + ".articles[?(@.itm8 == '" + SMALL + "')].promotion", contains(true)))
                .andExpect(jsonPath(BLUEBERRY + ".articles[?(@.itm8 == '" + LARGE + "')].promotion", contains(false)))
                .andExpect(jsonPath("$.items[?(@.name == 'Marchew')].quantity", contains(11)));
        // Gazetka bez niższej ceny prawie nie zmienia sprzedaży.
        jdbc.update("update produce_leaflet_lines set sale_price = 7.99, card_price = null where id = ?::uuid", line);
        mvc.perform(proposal()).andExpect(jsonPath(BLUEBERRY + ".quantity", contains(4.1)));
        mvc.perform(put(path("/leaflets/lines/" + line + "/kind")).cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"kindId\":null}")).andExpect(status().isOk());
        mvc.perform(proposal()).andExpect(jsonPath(BLUEBERRY + ".quantity", contains(4.0)))
                .andExpect(jsonPath(BLUEBERRY + ".promotions[*]", hasSize(0)));
    }

    /** Ilości z formularzy: do następnej dostawy formularza, ostatnia do końca promocji, a stała oferta to nie promocja. */
    @Test
    void formsGetQuantityForEachDelivery() throws Exception {
        build();
        LocalDate day = quietAhead();
        // Rozrzuty dzień przed dostawą: dostawy w day i day+2, gazetka do day+4.
        String leaflet = form(5001, true, day, day.plusDays(4), day.minusDays(1), day.plusDays(1));
        String matched = line(leaflet, 1, "MARCHEW GAZETKA", "Marchew", "MARCHEW LUZ");
        String fresh = line(leaflet, 2, "BORÓWKA SHAKER 300G", "Borówka", null);
        String offer = form(5002, false, day, day.plusDays(6), day.minusDays(1));
        String repeated = line(offer, 1, "MARCHEW OFERTA", "Marchew", "MARCHEW LUZ");
        String unknown = line(offer, 2, "BORÓWKA INNA", "Borówka", null);
        String json = mvc.perform(get(path("/leaflets/quantities")).cookie(owner)).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertThat(JsonPath.<List<String>>read(json, quantity(matched) + ".day"))
                .containsExactly(day.toString(), day.plusDays(2).toString());
        assertThat(JsonPath.<List<String>>read(json, quantity(matched) + ".lastDay"))
                .containsExactly(day.plusDays(1).toString(), day.plusDays(4).toString());
        List<Double> carrots = numbers(json, quantity(matched) + ".quantity");
        // 2 i 3 dni po 5,5 kg, razy promocja.
        assertThat(carrots.get(0)).isGreaterThan(11);
        assertThat(carrots.get(1)).isGreaterThan(carrots.get(0) * 1.3);
        // Nowa borówka: trzeci artykuł rodzaju, w sztukach po 300 g.
        assertThat(JsonPath.<List<Boolean>>read(json, quantity(fresh) + ".estimate")).containsOnly(true);
        assertThat(JsonPath.<List<Boolean>>read(json, quantity(fresh) + ".kilograms")).containsOnly(false);
        assertThat(JsonPath.<List<Integer>>read(json, quantity(repeated) + ".otherForm")).containsExactly(5001);
        assertThat(JsonPath.<List<Object>>read(json, quantity(unknown))).isEmpty();

        // Sama oferta nie podnosi prognozy.
        jdbc.update("update produce_leaflet_forms set replaced_at = now() where portal_number = 5001");
        json = mvc.perform(get(path("/leaflets/quantities")).cookie(owner)).andReturn().getResponse()
                .getContentAsString();
        assertThat(numbers(json, quantity(repeated) + ".quantity").getFirst()).isBetween(30.0, 45.0);
    }

    @Test
    void deliveryDayExceptions() throws Exception {
        LocalDate tuesday = LocalDate.now().plusDays(7);
        while (!com.intermanage.backend.produceorder.component.DeliveryDays.isRegular(tuesday)) {
            tuesday = tuesday.plusDays(1);
        }
        LocalDate other = tuesday.plusDays(1);
        String extra = JsonPath.read(addDay(other).andExpect(status().isOk())
                .andExpect(jsonPath("$.delivers").value(true)).andReturn().getResponse().getContentAsString(), "$.id");
        addDay(tuesday).andExpect(jsonPath("$.delivers").value(false));
        addDay(other).andExpect(status().isConflict());
        mvc.perform(delete(path("/delivery-days/" + extra)).cookie(owner).with(csrf())).andExpect(status().isOk());
        mvc.perform(get(path("/delivery-days")).cookie(owner))
                .andExpect(jsonPath("$.exceptions[*].day", contains(tuesday.toString())));
        mvc.perform(post(path("/delivery-days/" + extra + "/restore")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(get(path("/delivery-days")).cookie(owner)).andExpect(jsonPath("$.exceptions", hasSize(2)));
    }

    private ResultActions addDay(LocalDate day) throws Exception {
        return mvc.perform(post(path("/delivery-days")).cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content("{\"day\":\"" + day + "\"}"));
    }

    /** Dzień w przyszłości, po którym przez tydzień nie ma świąt. */
    private static LocalDate quietAhead() {
        LocalDate day = LocalDate.now().plusDays(2);
        while (Stream.iterate(day, next -> next.plusDays(1)).limit(7).anyMatch(next ->
                com.intermanage.backend.staff.component.ScheduleCalendar.isClosed(next))) {
            day = day.plusDays(1);
        }
        return day;
    }

    private static String quantity(String line) {
        return "$.lines[?(@.lineId == '" + line + "')].deliveries[*]";
    }

    private static List<Double> numbers(String json, String path) {
        return JsonPath.<List<Number>>read(json, path).stream().map(Number::doubleValue).toList();
    }

    private String form(int number, boolean promotional, LocalDate from, LocalDate to, LocalDate... dispatches) {
        String days = Stream.of(dispatches).map(LocalDate::toString).collect(java.util.stream.Collectors.joining(",", "{", "}"));
        return jdbc.queryForObject("""
                insert into produce_leaflet_forms (id, source_key, portal_number, title, promotional, valid_from,
                    valid_to, deliveries, first_seen_at, last_seen_at, read_at)
                values (gen_random_uuid(), ?, ?, 'FORMULARZ', ?, ?, ?, ?::date[], now(), now(), now()) returning id""",
                String.class, number + "-" + ThreadLocalRandom.current().nextInt(1, 1_000_000_000), number, promotional,
                from, to, days);
    }

    private String line(String form, int no, String name, String kind, String article) {
        return jdbc.queryForObject("""
                insert into produce_leaflet_lines (id, form_id, line_no, name, kind_id, name_keys)
                select gen_random_uuid(), ?::uuid, ?, ?, k.id,
                    array(select name_key from produce_kind_names where sample_name = ?)
                from produce_kinds k where k.name = ? returning id""", String.class, form, no, name, article, kind);
    }

    /** Gazetka jest krajowa, a wgrał ją na razie tylko sąsiad. */
    @Test
    void leafletFromNeighbourRaisesForecast() throws Exception {
        build();
        String leaflet = jdbc.queryForObject("""
                insert into promo_leaflets (store_id, year, week, file_name, line_count)
                values (?::uuid, 2026, 1, 'gazetka.xlsx', 1) returning id""", String.class, neighbour);
        jdbc.update("""
                insert into promo_leaflet_lines (leaflet_id, line_no, date_from, date_to, itm8, ean, name)
                values (?::uuid, 1, ?, ?, '801', '590000000801', 'BORÓWKA')""",
                leaflet, last.plusDays(2), last.plusDays(8));
        mvc.perform(proposal())
                .andExpect(jsonPath(BLUEBERRY + ".flags[*]", hasItem("PROMOTION")))
                .andExpect(jsonPath(BLUEBERRY + ".quantity", contains(5.0)));
    }

    @Test
    void stockCountsOnlyWhenTurnedOn() throws Exception {
        build();
        LocalDate today = LocalDate.now(com.intermanage.backend.common.component.StoreTime.ZONE);
        assertThat(quantity(today)).isGreaterThan(0);
        mvc.perform(put(path("/settings")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"useStock\":true}")).andExpect(status().isOk());
        // 400 sztuk każdego opakowania na stanie wystarczy na długo.
        assertThat(quantity(today)).isZero();
        // Przeszły dzień: stanu z tamtego dnia nie znamy.
        mvc.perform(proposal()).andExpect(jsonPath("$.useStock").value(true))
                .andExpect(jsonPath("$.stockUsed").value(false));
    }

    @Test
    void editsAndRestoresKinds() throws Exception {
        build();
        String json = mvc.perform(calendar()).andReturn().getResponse().getContentAsString();
        String carrot = JsonPath.<List<String>>read(json, "$.kinds[?(@.name == 'Marchew')].id").getFirst();
        mvc.perform(delete(path("/calendar/kinds/" + carrot)).cookie(owner).with(csrf())).andExpect(status().isOk());
        mvc.perform(proposal()).andExpect(jsonPath("$.items", hasSize(1)));
        mvc.perform(post(path("/calendar/kinds/" + carrot + "/restore")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(put(path("/calendar/kinds/" + carrot)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(kind("Borówka")))
                .andExpect(status().isConflict());
        mvc.perform(put(path("/calendar/kinds/" + carrot)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content(kind("Marchewka")))
                .andExpect(status().isOk());
        mvc.perform(put(path("/calendar/names")).cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content("{\"nameKey\":\"borowka 125g\",\"kindId\":null}")).andExpect(status().isOk());
        mvc.perform(proposal()).andExpect(jsonPath("$.items[*].name", contains("Marchewka", "Borówka")))
                .andExpect(jsonPath(BLUEBERRY + ".quantity", contains(2.0)));
    }

    @Test
    void rejectsWrongDates() throws Exception {
        mvc.perform(get(path("/proposal")).cookie(owner).param("orderDate", last.toString())
                .param("deliveryDate", last.minusDays(1).toString()).param("nextDeliveryDate", last.toString()))
                .andExpect(status().isBadRequest());
    }

    private static String kind(String name) {
        return "{\"name\":\"" + name + "\",\"category\":\"VEGETABLE\",\"core\":true,\"monthDemand\":" + ALL_YEAR
                + ",\"monthOrigins\":\"PPPPPPPPPPPP\",\"shelfLifeDays\":10,\"note\":\"\"}";
    }

    private double quantity(LocalDate order) throws Exception {
        String json = mvc.perform(get(path("/proposal")).cookie(owner).param("orderDate", order.toString())
                        .param("deliveryDate", order.plusDays(1).toString())
                        .param("nextDeliveryDate", order.plusDays(7).toString()))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        return new BigDecimal(JsonPath.<List<Object>>read(json, BLUEBERRY + ".quantity").getFirst().toString())
                .doubleValue();
    }

    private void build() throws Exception {
        mvc.perform(post(path("/calendar/build")).cookie(owner).with(csrf())).andExpect(status().isOk());
        for (int i = 0; i < 100; i++) {
            String json = mvc.perform(calendar()).andReturn().getResponse().getContentAsString();
            if (!"RUNNING".equals(JsonPath.read(json, "$.run.status"))) {
                return;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("Kalendarz nie skończył się budować");
    }

    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder calendar() {
        return get(path("/calendar")).cookie(owner);
    }

    /** Zamówienie w ostatnim dniu + 1, dostawa dzień później, na 2 dni. */
    private org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder proposal() {
        return get(path("/proposal")).cookie(owner).param("orderDate", last.plusDays(1).toString())
                .param("deliveryDate", last.plusDays(2).toString())
                .param("nextDeliveryDate", last.plusDays(4).toString());
    }

    private String path(String path) {
        return "/api/stores/" + store + "/produce-orders" + path;
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        ResultActions created = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"));
        return JsonPath.read(created.andExpect(status().isCreated()).andReturn().getResponse().getContentAsString(),
                "$.id");
    }
}
