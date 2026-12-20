package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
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
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;
import com.intermanage.backend.offer.dto.OfferItem;
import com.intermanage.backend.offer.entity.SupplierOffer;
import com.intermanage.backend.offer.repository.SupplierOfferRepository;
import com.intermanage.backend.offer.service.OfferCatalogService;
import com.intermanage.backend.offer.service.OfferNomenclatureService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

/**
 * Zamawiacz z ofert hurtowni: codzienna oferta odświeża katalog zamiast wgrywać go od nowa, lista łączy ceny hurtowni z
 * danymi sklepu i sklepów zaprzyjaźnionych, a złożone zamówienie trafia do historii ze swoją sprzedażą.
 */
@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela",
        "app.ksef.sync-enabled=false",
        "app.mail.inbox.host=",
        "app.offers.warm-up=false"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class OfferBoardIntegrationTests {

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Autowired
    PasswordEncoder passwordEncoder;

    @Autowired
    OfferCatalogService catalog;

    @Autowired
    OfferNomenclatureService nomenclature;

    @Autowired
    SupplierOfferRepository offers;

    private Cookie owner;
    private String store;
    private String friend;
    private String storeImport;
    private String friendImport;
    private String sender;

    /** Osobne kody w każdym teście: katalog hurtowni i baza są wspólne. */
    private final long prefix = ThreadLocalRandom.current().nextLong(590_000_000L, 599_999_999L);

    @BeforeEach
    void setUp() throws Exception {
        owner = login("wlasciciel", "haslo-wlasciciela");
        store = createStore();
        friend = createStore();
        storeImport = productImport(store);
        friendImport = productImport(friend);
        sender = sender("Hurtownia A");
    }

    @Test
    void dailyOfferRefreshesCatalogInsteadOfLoadingItAgain() throws Exception {
        Instant yesterday = Instant.now().minusSeconds(86_400);
        offer(sender, yesterday, item(1, "Kawa", "20.00"), item(2, "Herbata", "5.00"), item(3, "Cukier", "3.00"));
        offer(sender, Instant.now(), item(1, "Kawa", "18.50"), item(2, "Herbata", "5.00"), item(4, "Kakao", "7.00"));

        assertThat(count("select count(*) from offer_products where sender_id = ?::uuid")).isEqualTo(4);
        assertThat(count("select count(*) from offer_products where sender_id = ?::uuid and active")).isEqualTo(3);
        // Wiersz powstaje tylko dla zmienionej ceny, a pozycji pliku nie zapisujemy wcale.
        assertThat(count("""
                select count(*) from offer_product_prices h join offer_products p on p.id = h.product_id
                where p.sender_id = ?::uuid and h.net_price = 20""")).isEqualTo(1);
        assertThat(count("""
                select count(*) from supplier_offer_lines l join supplier_offers o on o.id = l.offer_id
                where o.sender_id = ?::uuid""")).isZero();
        assertThat(jdbc.queryForObject("""
                select new_count || '/' || deactivated_count || '/' || price_changed_count from supplier_offers
                where sender_id = ?::uuid order by offered_at desc limit 1""", String.class, sender)).isEqualTo("1/1/1");

        items(owner, "sort", "NAME").andExpect(jsonPath("$.total").value(3))
                .andExpect(jsonPath("$.items[1].name").value("Kakao"))
                .andExpect(jsonPath("$.items[2].offers[0].netPrice").value(18.5))
                .andExpect(jsonPath("$.items[2].offers[0].previousNetPrice").value(20.0));

        // Towar wraca do oferty: ten sam wiersz znów jest aktywny. Spóźniony stary mail niczego nie zmienia.
        offer(sender, Instant.now().plusSeconds(5), item(1, "Kawa", "18.50"), item(3, "Cukier", "3.00"));
        offer(sender, yesterday, item(2, "Herbata", "1.00"));
        assertThat(count("select count(*) from offer_products where sender_id = ?::uuid")).isEqualTo(4);
        items(owner, "sort", "NAME").andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.items[0].name").value("Cukier"));
    }

    @Test
    void shortFileDoesNotDeactivateWholeCatalog() {
        OfferItem[] full = new OfferItem[240];
        for (int i = 0; i < full.length; i++) {
            full[i] = item(i, "Towar " + i, "1.00");
        }
        offer(sender, Instant.now().minusSeconds(60), full);
        offer(sender, Instant.now(), item(1, "Towar 1", "0.90"));
        assertThat(count("select count(*) from offer_products where sender_id = ?::uuid and active")).isEqualTo(240);
        assertThat(count("select count(*) from supplier_offers where sender_id = ?::uuid and partial")).isEqualTo(1);
        assertThat(count("select count(*) from offer_products where sender_id = ?::uuid and net_price = 0.9"))
                .isEqualTo(1);
    }

    @Test
    void employeeOfOneStoreSeesFriendsDataWithoutAccessToTheirStatistics() throws Exception {
        partners(store, friend);
        // Nasz sklep: kupiony po 10, stan 4. Sąsiad ma też towar, którego u nas nie ma.
        product(store, storeImport, "1", 1, "KAWA", "4", "10.00", "15.00", "010101");
        product(friend, friendImport, "1", 1, "KAWA", "9", "9.00", "16.00", "010101");
        product(friend, friendImport, "2", 2, "HERBATA", "30", "5.00", "8.00", "020202");
        LocalDate today = LocalDate.now();
        delivery(store, "1", today.minusDays(20), "12", "120", "7", "MAKRO");
        delivery(friend, "1", today.minusDays(5), "10", "90", "9", "EUROCASH");
        delivery(friend, "1", today.minusDays(8), "10", "95", "11", "Makro");
        delivery(friend, "2", today.minusDays(14), "40", "200", "9", "EUROCASH");
        delivery(friend, "2", today.minusDays(300), "40", "160", "12", "STARY DOSTAWCA");
        sale(friend, "2", today.minusDays(14), "20", "160");
        sale(friend, "2", today.minusDays(1), "8", "64");
        offer(sender, Instant.now(), item(1, "Kawa mielona", "7.50"), item(2, "Herbata czarna", "5.50"));

        Cookie employee = employee("{\"SUPPLIER_OFFERS\":\"VIEW\"}");
        items(employee, "sort", "NAME")
                .andExpect(jsonPath("$.total").value(2))
                // Herbaty u nas nie ma: rotacja sąsiada (28 szt. w 14 dni) jako potencjał.
                .andExpect(jsonPath("$.items[0].article").value(nullValue()))
                .andExpect(jsonPath("$.items[0].potential.weekly").value(14.0))
                .andExpect(jsonPath("$.items[0].purchases", hasSize(1)))
                .andExpect(jsonPath("$.items[0].reference.own").value(false))
                .andExpect(jsonPath("$.items[0].stores[0].accessible").value(false))
                .andExpect(jsonPath("$.items[0].stores[0].salePrice").value(8.0))
                // Marża sąsiada: (8 / 1,23 − 5) / 8.
                .andExpect(jsonPath("$.items[0].stores[0].marginPercent").value(18.8))
                // Kawa: ten sam dostawca z dwóch sklepów liczy się raz, od najnowszej dostawy.
                .andExpect(jsonPath("$.items[1].article.stock").value(4))
                .andExpect(jsonPath("$.items[1].purchases", hasSize(2)))
                .andExpect(jsonPath("$.items[1].purchases[0].supplierName").value("EUROCASH"))
                .andExpect(jsonPath("$.items[1].purchases[0].price").value(9.0))
                .andExpect(jsonPath("$.items[1].purchases[1].supplierName").value("Makro"))
                // Porównanie z naszą ostatnią dostawą (10 zł), nie z tańszą u sąsiada.
                .andExpect(jsonPath("$.items[1].reference.own").value(true))
                .andExpect(jsonPath("$.items[1].difference").value(-25.0))
                .andExpect(jsonPath("$.items[1].deal").value(true));
        items(employee, "deals", "ONLY").andExpect(jsonPath("$.total").value(1));
        items(employee, "deals", "WITHOUT").andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.deals").value(1))
                .andExpect(jsonPath("$.items[0].deal").value(false));
        items(employee, "known", "NEW").andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Herbata czarna"));
        items(owner, "sort", "NAME").andExpect(jsonPath("$.items[0].stores[0].accessible").value(true));

        // Bez zaakceptowanej znajomości danych drugiego sklepu nie ma.
        jdbc.update("update store_partners set deleted_at = now() where store_id = ?::uuid", store);
        items(employee, "sort", "NAME").andExpect(jsonPath("$.items[0].stores", hasSize(0)))
                .andExpect(jsonPath("$.items[0].potential").value(nullValue()));
    }

    @Test
    void cadencierArticlesAreHiddenUnlessClearlyCheaperThanBase() throws Exception {
        product(store, storeImport, "1", 1, "MLEKO", "1", "10.00", "15.00", "010101");
        product(store, storeImport, "2", 2, "MASLO", "1", "10.00", "15.00", "010101");
        product(store, storeImport, "3", 3, "SER", "1", "10.00", "15.00", "010101");
        cadencier(store, "1", "2");
        for (String itm8 : List.of("1", "2")) {
            delivery(store, itm8, LocalDate.now().minusDays(10), "10", "100", "538", "SCA PR");
        }
        offer(sender, Instant.now(), item(1, "Mleko", "9.00"), item(2, "Maslo", "8.00"), item(3, "Ser", "9.00"));

        // Mleko tańsze od bazy o 10% zostaje schowane, masło o 20% nie.
        items(owner, "sort", "NAME").andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.hiddenCadencier").value(1))
                .andExpect(jsonPath("$.items[0].name").value("Maslo"))
                .andExpect(jsonPath("$.items[0].cadencier").value(true))
                .andExpect(jsonPath("$.items[0].baseDifference").value(-20.0));
        items(owner, "cadencier", "ALL").andExpect(jsonPath("$.total").value(3));
        items(owner, "cadencier", "ONLY").andExpect(jsonPath("$.total").value(2));

        // Próg zmienia osoba z edycją.
        String body = "{\"baseDiscountPercent\":8,\"dealPercent\":25}";
        mvc.perform(put(url("/settings")).cookie(employee("{\"SUPPLIER_OFFERS\":\"VIEW\"}")).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isForbidden());
        mvc.perform(put(url("/settings")).cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isOk());
        items(owner, "sort", "NAME").andExpect(jsonPath("$.total").value(3));
        mvc.perform(get(url("")).cookie(owner)).andExpect(jsonPath("$.settings.dealPercent").value(25));
    }

    @Test
    void subfamilyIsTheMostCommonOneAndSameEanOfTwoWholesalersIsOneRow() throws Exception {
        String third = createStore();
        product(store, storeImport, "1", 1, "SOK", "1", "2.00", "4.00", "030303");
        product(friend, friendImport, "1", 1, "SOK", "1", "2.00", "4.00", "040404");
        product(third, productImport(third), "1", 1, "SOK", "1", "2.00", "4.00", "040404");
        String other = sender("Hurtownia B");
        offer(sender, Instant.now(), item(1, "Sok", "2.10"));
        offer(other, Instant.now(), item(1, "Sok 1l", "1.90"));
        nomenclature.assignKnown();
        // Zmiana katalogu w tle jest już zapisana, a lista czyta podrodziny po niej.
        mvc.perform(delete(url("/senders/" + sender("Pusta"))).cookie(owner).with(csrf()));

        mvc.perform(get(url("/items")).param("senders", sender, other).param("nomenclatures", "0404").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(1))
                .andExpect(jsonPath("$.items[0].subfamilyCode").value("040404"))
                .andExpect(jsonPath("$.items[0].subfamilyByAi").value(false))
                .andExpect(jsonPath("$.items[0].offers", hasSize(2)))
                .andExpect(jsonPath("$.items[0].offers[0].senderName").value("Hurtownia B"));
        items(owner, "nomenclatures", "0303").andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void pricesAreComparedPerPiece() throws Exception {
        // Czteropak w kartotece, hurtownia podaje cenę puszki; aromat odwrotnie: hurtownia sprzedaje 24 naraz.
        product(store, storeImport, "1", 1, "PIWO 4X0,5L PUSZKA", "5", "12.00", "18.00", "010101");
        product(store, storeImport, "2", 2, "AROMAT 12G", "7", "1.25", "2.50", "010101");
        product(store, storeImport, "3", 3, "NAPOJ 0,5L", "7", "2.00", "3.50", "010101");
        offer(sender, Instant.now(), unit(1, "Piwo Puszka /4*0.5L/", "szt.", "2.40", 24),
                unit(2, "Aromat 12G A'24", "szt", "24.00", 1), unit(3, "Napój Przecena Termin", "szt", "0.50", 6),
                unit(4, "Zupa Przecena Termin 12.01", "szt", "1.50", 6));

        items(owner, "sort", "NAME")
                .andExpect(jsonPath("$.items[0].offers[0].piecePrice").value(1.0))
                .andExpect(jsonPath("$.items[0].offers[0].pieces").value(24))
                .andExpect(jsonPath("$.items[0].offers[0].netPrice").value(24.0))
                .andExpect(jsonPath("$.items[0].difference").value(-20.0))
                .andExpect(jsonPath("$.items[0].article.stock").value(7))
                // Prawdziwa wyprzedaż zostaje przeceną, tylko z ostrzeżeniem.
                .andExpect(jsonPath("$.items[1].difference").value(-75.0))
                .andExpect(jsonPath("$.items[1].suspicious").value(true))
                .andExpect(jsonPath("$.items[1].deal").value(true))
                .andExpect(jsonPath("$.items[2].pieces").value(4))
                .andExpect(jsonPath("$.items[2].offers[0].piecePrice").value(2.4))
                .andExpect(jsonPath("$.items[2].reference.price").value(3.0))
                .andExpect(jsonPath("$.items[2].difference").value(-20.0))
                .andExpect(jsonPath("$.items[2].article.stock").value(20))
                .andExpect(jsonPath("$.items[2].article.salePrice").value(4.5));
        // Przecena hurtowni liczy się także bez naszej ceny do porównania.
        items(owner, "deals", "ONLY").andExpect(jsonPath("$.total").value(4));
        items(owner, "query", "zupa").andExpect(jsonPath("$.items[0].deal").value(true));
        items(owner, "deals", "WITHOUT").andExpect(jsonPath("$.total").value(0));
    }

    @Test
    void confirmedOrderKeepsItsPricesAndShowsHowItSold() throws Exception {
        product(store, storeImport, "1", 1, "KAWA", "4", "10.00", "15.00", "010101");
        offer(sender, Instant.now().minusSeconds(10), item(1, "Kawa", "8.00"), item(2, "Nowość", "2.00"));
        long coffee = productId(1);
        long novelty = productId(2);
        String cart = "{\"items\":[{\"id\":" + coffee + ",\"quantity\":24},{\"id\":" + novelty + ",\"quantity\":6}]}";
        Cookie employee = employee("{\"SUPPLIER_OFFERS\":\"VIEW\"}");

        send(employee, "/cart", cart).andExpect(status().isOk()).andExpect(jsonPath("$", hasSize(2)))
                .andExpect(jsonPath("$[0].available").value(true));
        byte[] file = send(employee, "/cart/xlsx", cart).andExpect(status().isOk())
                .andExpect(content().contentType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
                .andReturn().getResponse().getContentAsByteArray();
        assertThat(file).startsWith('P', 'K');

        String json = send(employee, "/orders", cart).andExpect(status().isCreated())
                .andExpect(jsonPath("$[0].lineCount").value(2))
                .andExpect(jsonPath("$[0].netTotal").value(204.0))
                .andExpect(jsonPath("$[0].grossTotal").value(250.92))
                .andReturn().getResponse().getContentAsString();
        String order = JsonPath.read(json, "$[0].id");

        // Jutrzejsza oferta: droższa kawa, nowości już nie ma. Zamówienie trzyma ceny z chwili złożenia.
        offer(sender, Instant.now(), item(1, "Kawa", "9.00"));
        send(employee, "/cart", cart).andExpect(jsonPath("$[?(@.id == " + novelty + ")].available").value(false));
        send(employee, "/orders", cart).andExpect(status().isConflict());

        // Zamówienie sprzed 3 dni, przyjęte przedwczoraj: liczy się sprzedaż od dostawy, nie wcześniejsza.
        LocalDate today = LocalDate.now();
        jdbc.update("update offer_orders set ordered_at = now() - interval '3 days' where id = ?::uuid", order);
        delivery(store, "1", today.minusDays(2), "24", "192", "7", "HURTOWNIA");
        sale(store, "1", today.minusDays(3), "5", "75");
        sale(store, "1", today.minusDays(1), "6", "90");
        mvc.perform(get(url("/orders/" + order)).cookie(employee)).andExpect(status().isOk())
                .andExpect(jsonPath("$.deliveredLines").value(1))
                .andExpect(jsonPath("$.soldGross").value(90.0))
                .andExpect(jsonPath("$.lines[0].netPrice").value(8.0))
                .andExpect(jsonPath("$.lines[0].deliveredQuantity").value(24.0))
                .andExpect(jsonPath("$.lines[0].soldQuantity").value(6.0))
                .andExpect(jsonPath("$.lines[0].soldPercent").value(25))
                .andExpect(jsonPath("$.lines[1].deliveredOn").value(nullValue()));
        mvc.perform(get(url("/orders/" + order + "/xlsx")).cookie(employee)).andExpect(status().isOk());

        // Usunięcie to znacznik z powrotem; inny sklep zamówienia nie widzi.
        mvc.perform(get("/api/stores/" + friend + "/supplier-offers/orders/" + order).cookie(owner))
                .andExpect(status().isNotFound());
        mvc.perform(delete(url("/orders/" + order)).cookie(employee).with(csrf())).andExpect(status().isNoContent());
        mvc.perform(get(url("/orders")).cookie(employee)).andExpect(jsonPath("$", hasSize(0)));
        mvc.perform(post(url("/orders/" + order + "/restore")).cookie(employee).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(url("/orders")).cookie(employee)).andExpect(jsonPath("$", hasSize(1)));
    }

    private OfferItem item(int no, String name, String price) {
        return new OfferItem(name, ean(no), "nr" + no, BigDecimal.valueOf(23), "szt", new BigDecimal(price),
                BigDecimal.valueOf(12), null, false);
    }

    private OfferItem unit(int no, String name, String unit, String price, int pack) {
        return new OfferItem(name, ean(no), "nr" + no, BigDecimal.valueOf(23), unit, new BigDecimal(price),
                BigDecimal.valueOf(pack), null, false);
    }

    private String ean(int no) {
        return prefix + String.format("%04d", no);
    }

    private void offer(String senderId, Instant at, OfferItem... items) {
        UUID mail = UUID.randomUUID();
        jdbc.update("""
                insert into inbound_mails (id, mailbox, message_id, fetched_at, raw)
                values (?, 'test', ?, now(), ''::bytea)""", mail, mail.toString());
        SupplierOffer offer = offers.save(new SupplierOffer(mail, UUID.fromString(senderId), "oferta.txt", "Hurtownia",
                "a@b.pl", at, items.length));
        catalog.apply(offer, List.of(items));
    }

    private String sender(String name) {
        return jdbc.queryForObject("""
                insert into offer_senders (id, address, name, created_at)
                values (gen_random_uuid(), ?, ?, now()) returning id::text""", String.class,
                UUID.randomUUID() + "@test.pl", name);
    }

    private ResultActions items(Cookie cookie, String param, String value) throws Exception {
        return mvc.perform(get(url("/items")).param("senders", sender).param(param, value).cookie(cookie))
                .andExpect(status().isOk());
    }

    private ResultActions send(Cookie cookie, String path, String body) throws Exception {
        return mvc.perform(post(url(path)).cookie(cookie).with(csrf()).contentType(MediaType.APPLICATION_JSON)
                .content(body));
    }

    private int count(String sql) {
        return jdbc.queryForObject(sql, Integer.class, sender);
    }

    private long productId(int no) {
        return jdbc.queryForObject("select id from offer_products where sender_id = ?::uuid and ean = ?", Long.class,
                sender, ean(no));
    }

    private String productImport(String storeId) {
        return jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, report_generated_at, total_rows, created_count,
                    updated_count, unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', now(), 1, 1, 0, 0, 0) returning id::text""", String.class, storeId);
    }

    private static String itm8(String no) {
        return "0".repeat(13 - 7) + "500000" + no;
    }

    private void product(String storeId, String importId, String no, int eanNo, String name, String stock,
            String purchase, String sale, String subfamily) {
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, stock, purchase_price, sale_price, active,
                    nomenclature, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, ?::numeric, ?::numeric, ?::numeric, true, ?, ?::uuid, ?::uuid)""",
                storeId, itm8(no), ean(eanNo), name, stock, purchase, sale,
                subfamily.replaceAll("(..)(?=.)", "$1 "), importId, importId);
    }

    private void cadencier(String storeId, String... numbers) {
        String id = jdbc.queryForObject("""
                insert into cadencier_imports (store_id, file_name, total_rows)
                values (?::uuid, 'cad.xlsx', 1) returning id::text""", String.class, storeId);
        for (String no : numbers) {
            jdbc.update("insert into cadencier_items (store_id, itm8, import_id) values (?::uuid, ?, ?::uuid)",
                    storeId, itm8(no), id);
        }
    }

    private void delivery(String storeId, String no, LocalDate day, String quantity, String value, String supplier,
            String supplierName) {
        String documentImport = jdbc.queryForObject("""
                insert into document_imports (store_id, file_name, total_lines, saved_lines, created_count,
                    updated_count, skipped_lines)
                values (?::uuid, 'pz.xlsx', 1, 1, 1, 0, 0) returning id::text""", String.class, storeId);
        String document = jdbc.queryForObject("""
                insert into documents (store_id, type, number, document_date, line_count, purchase_value,
                    sale_value_gross, first_import_id, last_import_id)
                values (?::uuid, 'PZ', ?, ?::timestamp, 1, ?::numeric, 0, ?::uuid, ?::uuid) returning id::text""",
                String.class, storeId, UUID.randomUUID().toString().substring(0, 20), day.toString(), value,
                documentImport, documentImport);
        jdbc.update("""
                insert into document_lines (document_id, line_number, itm8, quantity, purchase_value, supplier_code,
                    supplier_name)
                values (?::uuid, 1, ?, ?::numeric, ?::numeric, ?, ?)""", document, itm8(no), quantity, value,
                supplier, supplierName);
    }

    private void sale(String storeId, String no, LocalDate day, String quantity, String gross) {
        String salesImport = jdbc.queryForObject("""
                insert into sales_imports (store_id, file_name, report_generated_at, period_from, period_to,
                    total_rows, created_count, existing_count, conflict_count)
                values (?::uuid, 'sprzedaz.xlsx', now(), ?::date, ?::date, 1, 1, 0, 0) returning id::text""",
                String.class, storeId, day.toString(), day.toString());
        jdbc.update("""
                insert into sales (store_id, sale_date, itm8, quantity, cost_value, sale_value_gross, vat_value,
                    margin_value, import_id)
                values (?::uuid, ?::date, ?, ?::numeric, 0, ?::numeric, 0, 1, ?::uuid)""",
                storeId, day.toString(), itm8(no), quantity, gross, salesImport);
    }

    private void partners(String first, String second) {
        jdbc.update("""
                insert into store_partners (store_id, partner_store_id, invited_at, accepted_at)
                values (?::uuid, ?::uuid, now(), now())""", first, second);
    }

    private String url(String path) {
        return "/api/stores/" + store + "/supplier-offers" + path;
    }

    private String createStore() throws Exception {
        String number = String.valueOf(ThreadLocalRandom.current().nextLong(1_000_000, 9_999_999_999L));
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep " + number + "\",\"active\":true}"))
                .andExpect(status().isCreated())
                .andReturn().getResponse().getContentAsString();
        return JsonPath.read(json, "$.id");
    }


    private Cookie employee(String permissions) throws Exception {
        String roleId = TestRanks.role(jdbc, permissions);
        String username = "ob" + UUID.randomUUID().toString().substring(0, 8);
        String userId = jdbc.queryForObject("""
                insert into users (username, display_name, password_hash, role_id)
                values (?, 'Pracownik', ?, ?::uuid) returning id""", String.class,
                username, passwordEncoder.encode("haslo-pracownika"), roleId);
        TestRanks.join(jdbc, userId, store);
        return login(username, "haslo-pracownika");
    }

    private Cookie login(String username, String password) throws Exception {
        return mvc.perform(post("/api/auth/login").with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"username\":\"" + username + "\",\"password\":\"" + password + "\"}"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getCookie(JwtService.COOKIE_NAME);
    }
}
