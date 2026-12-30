package com.intermanage.backend;

import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.nullValue;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import com.intermanage.backend.auth.security.JwtService;
import com.jayway.jsonpath.JsonPath;

import jakarta.servlet.http.Cookie;

@SpringBootTest(properties = {
        "app.bootstrap.owner-username=wlasciciel",
        "app.bootstrap.owner-password=haslo-wlasciciela"
})
@AutoConfigureMockMvc
@Import({TestcontainersConfiguration.class, RecordingAccountMailer.Config.class})
class SupplierGratisIntegrationTests {

    /** Kolumny raportu "Lista dostawców" (pierwsze z kilkudziesięciu, reszty nie czytamy). */
    private static final String[] SUPPLIER_HEADER = {"Kod dost.", "Słowo klucz", "Nazwa firmy 1", "Nr Siret",
            "Nr VAT wewnątrzwspólnotowego", "Nazwa firmy 2", "Kod NIP", "Adres 1", "Adres 2", "Kod pocztowy",
            "Adres Dostawcy", "Telefon", "Faks", "Pochodz."};
    private static final String[] DOCUMENT_HEADER = {"Code nomenclature", "Libellé nomenclature", "Code fournisseur",
            "Libellé fournisseur", "Date Document", "Type Document", "Numéro document interne",
            "Numéro document fournisseur", "N° ligne", "ITM8", "EAN13", "Libellé article", "Marque", "Unité Mesure",
            "Quantité", "Prix achat FIFO", "Prix Vente actuel", "Prix vente document", "Valeur FIFO",
            "Valeur Vente TTC", "Valeur Vente HT", "TVA", "Valeur TVA", "Marge en valeur", "Marge en %"};

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcTemplate jdbc;

    @Test
    void importsSupplierListAndMergesLaterReports() throws Exception {
        Cookie owner = login();
        String storeNumber = storeNumber();
        String storeId = createStore(owner, storeNumber);

        uploadSuppliers(owner, storeId, supplierReport(storeNumber, 2,
                supplier("214", "MAZURSKIE", "MAZURSKIE MIODY BOGDAN", "PIASECKI SP. Z O. O.", "Bezpośr."),
                supplier("538", "SCAPR", "SCAPR POLSKA SP.Z.O.O.", "", "Baza")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalRows").value(2))
                .andExpect(jsonPath("$.createdCount").value(2))
                .andExpect(jsonPath("$.reportGeneratedAt").value("2026-10-25T12:46:21"));

        // Kolejna lista: zmieniona nazwa, nowy dostawca, brak SCAPR (zostaje w bazie).
        uploadSuppliers(owner, storeId, supplierReport(storeNumber, 2,
                supplier("214", "MAZURSKIE", "MAZURSKIE MIODY", "", "Bezpośr."),
                supplier("19", "TRYTOMA", "TRYTOMA SP. Z O.O.", "", "Bezpośr.")))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.createdCount").value(1))
                .andExpect(jsonPath("$.updatedCount").value(1))
                .andExpect(jsonPath("$.missingCount").value(1));

        mvc.perform(get(suppliersUrl(storeId)).cookie(owner))
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[?(@.code == '214')].name").value("MAZURSKIE MIODY"))
                .andExpect(jsonPath("$[?(@.code == '538')].name").value("SCAPR POLSKA SP.Z.O.O."))
                .andExpect(jsonPath("$[0].manual").value(false));
        mvc.perform(get(supplierImportsUrl(storeId)).cookie(owner))
                .andExpect(jsonPath("$.supplierCount").value(3))
                .andExpect(jsonPath("$.imports.length()").value(2));

        // Raport innego sklepu, niekompletny i z powtórzonym kodem.
        uploadSuppliers(owner, storeId, supplierReport("10023", 1, supplier("1", "X", "X", "", "Baza")))
                .andExpect(status().isConflict());
        uploadSuppliers(owner, storeId, supplierReport(storeNumber, 5, supplier("1", "X", "X", "", "Baza")))
                .andExpect(status().isBadRequest());
        uploadSuppliers(owner, storeId, supplierReport(storeNumber, 2,
                supplier("1", "X", "X", "", "Baza"), supplier("1", "Y", "Y", "", "Baza")))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.rowErrorCount").value(1));
    }

    @Test
    void keepsSupplierDetailsAndContacts() throws Exception {
        Cookie owner = login();
        String storeNumber = storeNumber();
        String storeId = createStore(owner, storeNumber);
        uploadSuppliers(owner, storeId, supplierReport(storeNumber, 1,
                supplier("214", "MAZURSKIE", "MAZURSKIE MIODY", "", "Bezpośr.")))
                .andExpect(status().isCreated());
        String imported = JsonPath.read(mvc.perform(get(suppliersUrl(storeId)).cookie(owner))
                .andReturn().getResponse().getContentAsString(), "$[0].id");
        String supplierUrl = suppliersUrl(storeId) + "/" + imported;

        // Dostawca z listy: nazwa przychodzi z raportu, więc zmiana nazwy jest pomijana; strona dostaje https://.
        send(owner, put(supplierUrl), """
                {"name":"Inna nazwa","website":" mazurskiemiody.pl ","email":"biuro@mazurskie.pl",
                 "phone":"89 123 45 67","notes":"Zamówienia do środy"}""")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("MAZURSKIE MIODY"))
                .andExpect(jsonPath("$.website").value("https://mazurskiemiody.pl"))
                .andExpect(jsonPath("$.listReportGeneratedAt").value("2026-10-25T12:46:21"))
                .andExpect(jsonPath("$.detailsUpdatedBy").isNotEmpty());
        send(owner, put(supplierUrl), "{\"email\":\"to nie mail\"}").andExpect(status().isBadRequest());

        // Kontakty: przedstawiciel trafia na listę, pusty kontakt jest odrzucany.
        send(owner, post(supplierUrl + "/contacts"), "{\"kind\":\"ACCOUNTING\",\"email\":\"faktury@mazurskie.pl\"}")
                .andExpect(status().isCreated());
        String contact = JsonPath.read(send(owner, post(supplierUrl + "/contacts"),
                        "{\"kind\":\"REPRESENTATIVE\",\"name\":\"Jan Kowalski\",\"phone\":\"600 100 200\"}")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.contacts.length()").value(2))
                .andExpect(jsonPath("$.contacts[0].kind").value("REPRESENTATIVE"))
                .andReturn().getResponse().getContentAsString(), "$.contacts[0].id");
        send(owner, post(supplierUrl + "/contacts"), "{\"kind\":\"OTHER\",\"jobTitle\":\"kierowca\"}")
                .andExpect(status().isBadRequest());
        mvc.perform(get(suppliersUrl(storeId)).cookie(owner))
                .andExpect(jsonPath("$[0].contactCount").value(2))
                .andExpect(jsonPath("$[0].representative.name").value("Jan Kowalski"));

        send(owner, put(supplierUrl + "/contacts/" + contact),
                "{\"kind\":\"REPRESENTATIVE\",\"name\":\"Jan Kowalski\",\"phone\":\"600 100 300\"}")
                .andExpect(jsonPath("$.contacts[0].phone").value("600 100 300"))
                .andExpect(jsonPath("$.contacts[0].updatedBy").isNotEmpty());
        mvc.perform(delete(supplierUrl + "/contacts/" + contact).cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.contacts.length()").value(1));
        mvc.perform(get(suppliersUrl(storeId)).cookie(owner))
                .andExpect(jsonPath("$[0].representative").value(nullValue()));
        mvc.perform(post(supplierUrl + "/contacts/" + contact + "/restore").cookie(owner).with(csrf()))
                .andExpect(jsonPath("$.contacts.length()").value(2));

        // Dostawca dodany ręcznie: nazwa, NIP i adres zmienia się w aplikacji.
        String manual = JsonPath.read(send(owner, post(suppliersUrl(storeId)), "{\"name\":\"Piekarnia Kłos\"}")
                .andReturn().getResponse().getContentAsString(), "$.id");
        send(owner, put(suppliersUrl(storeId) + "/" + manual),
                "{\"name\":\"Piekarnia Kłos s.c.\",\"nip\":\"929-124-30-24\",\"city\":\"Olsztyn\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.name").value("Piekarnia Kłos s.c."))
                .andExpect(jsonPath("$.nip").value("9291243024"))
                .andExpect(jsonPath("$.city").value("Olsztyn"))
                .andExpect(jsonPath("$.manual").value(true));
        send(owner, put(suppliersUrl(storeId) + "/" + manual), "{\"name\":\" \"}").andExpect(status().isBadRequest());

        // Import kolejnej listy nie rusza kartoteki.
        uploadSuppliers(owner, storeId, supplierReport(storeNumber, 1,
                supplier("214", "MAZURSKIE", "MAZURSKIE MIODY SP. Z O.O.", "", "Bezpośr.")))
                .andExpect(status().isCreated());
        mvc.perform(get(supplierUrl).cookie(owner))
                .andExpect(jsonPath("$.name").value("MAZURSKIE MIODY SP. Z O.O."))
                .andExpect(jsonPath("$.website").value("https://mazurskiemiody.pl"))
                .andExpect(jsonPath("$.contacts.length()").value(2));
    }

    @Test
    void sharesSupplierDetailsAcrossStoresOfOneCompany() throws Exception {
        Cookie owner = login();
        String nip = randomNip();
        String firstNumber = storeNumber();
        String secondNumber = storeNumber();
        String first = createStore(owner, firstNumber, nip);
        String second = createStore(owner, secondNumber, nip);
        String otherNumber = storeNumber();
        String other = createStore(owner, otherNumber, null);
        for (String[] store : new String[][] {{first, firstNumber}, {second, secondNumber}}) {
            uploadSuppliers(owner, store[0], supplierReport(store[1], 1,
                    supplier("214", "MAZURSKIE", "MAZURSKIE MIODY", "", "Bezpośr.")))
                    .andExpect(status().isCreated());
        }
        String firstSupplier = JsonPath.read(mvc.perform(get(suppliersUrl(first)).cookie(owner))
                .andReturn().getResponse().getContentAsString(), "$[0].id");
        String secondSupplier = JsonPath.read(mvc.perform(get(suppliersUrl(second)).cookie(owner))
                .andReturn().getResponse().getContentAsString(), "$[0].id");

        // Strona i przedstawiciel wpisane w pierwszym sklepie są od razu w drugim sklepie tej firmy.
        send(owner, put(suppliersUrl(first) + "/" + firstSupplier), "{\"website\":\"mazurskie.pl\"}")
                .andExpect(jsonPath("$.sharedWithStores.length()").value(1));
        send(owner, post(suppliersUrl(first) + "/" + firstSupplier + "/contacts"),
                "{\"kind\":\"REPRESENTATIVE\",\"name\":\"Jan Kowalski\"}")
                .andExpect(status().isCreated());
        mvc.perform(get(suppliersUrl(second)).cookie(owner))
                .andExpect(jsonPath("$[0].website").value("https://mazurskie.pl"))
                .andExpect(jsonPath("$[0].representative.name").value("Jan Kowalski"));
        String contact = JsonPath.read(mvc.perform(get(suppliersUrl(second) + "/" + secondSupplier).cookie(owner))
                .andExpect(jsonPath("$.contacts.length()").value(1))
                .andReturn().getResponse().getContentAsString(), "$.contacts[0].id");

        // Zmiana w drugim sklepie wraca do pierwszego.
        send(owner, put(suppliersUrl(second) + "/" + secondSupplier + "/contacts/" + contact),
                "{\"kind\":\"REPRESENTATIVE\",\"name\":\"Jan Kowalski\",\"phone\":\"600 100 200\"}")
                .andExpect(status().isOk());
        mvc.perform(get(suppliersUrl(first) + "/" + firstSupplier).cookie(owner))
                .andExpect(jsonPath("$.contacts[0].phone").value("600 100 200"));

        // Sklep innej firmy (tu bez NIP-u) ma własne dane.
        uploadSuppliers(owner, other, supplierReport(otherNumber, 1,
                supplier("214", "MAZURSKIE", "MAZURSKIE MIODY", "", "Bezpośr.")))
                .andExpect(status().isCreated());
        mvc.perform(get(suppliersUrl(other)).cookie(owner))
                .andExpect(jsonPath("$[0].website").value(nullValue()))
                .andExpect(jsonPath("$[0].contactCount").value(0));
    }

    /** Losowy NIP z poprawną cyfrą kontrolną. */
    private static String randomNip() {
        int[] weights = {6, 5, 7, 2, 3, 4, 5, 6, 7};
        while (true) {
            String digits = String.valueOf(ThreadLocalRandom.current().nextLong(100_000_000L, 1_000_000_000L));
            int sum = 0;
            for (int i = 0; i < 9; i++) {
                sum += weights[i] * (digits.charAt(i) - '0');
            }
            if (sum % 11 < 10) {
                return digits + sum % 11;
            }
        }
    }

    private ResultActions send(Cookie owner,
            org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder request, String json)
            throws Exception {
        return mvc.perform(request.cookie(owner).with(csrf()).contentType(MediaType.APPLICATION_JSON).content(json));
    }

    @Test
    void registersTransferAsGratisFromChosenSupplier() throws Exception {
        Cookie owner = login();
        String storeNumber = storeNumber();
        String storeId = createStore(owner, storeNumber);
        uploadSuppliers(owner, storeId, supplierReport(storeNumber, 1,
                supplier("214", "MAZURSKIE", "MAZURSKIE MIODY", "", "Bezpośr.")))
                .andExpect(status().isCreated());
        String imported = JsonPath.read(mvc.perform(get(suppliersUrl(storeId)).cookie(owner))
                .andReturn().getResponse().getContentAsString(), "$[0].id");

        // Dostawca spoza systemu sklepu: jest tylko w aplikacji, drugi o tej samej nazwie to pomyłka.
        String manual = JsonPath.read(mvc.perform(post(suppliersUrl(storeId)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"name\":\"  Przedstawiciel   Lubuskie \",\"nip\":\"929-124-30-24\"}"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.name").value("Przedstawiciel Lubuskie"))
                .andExpect(jsonPath("$.nip").value("9291243024"))
                .andExpect(jsonPath("$.code").value(nullValue()))
                .andExpect(jsonPath("$.manual").value(true))
                .andReturn().getResponse().getContentAsString(), "$.id");
        mvc.perform(post(suppliersUrl(storeId)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"przedstawiciel lubuskie\"}"))
                .andExpect(status().isConflict());
        mvc.perform(post(suppliersUrl(storeId)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\" \"}"))
                .andExpect(status().isBadRequest());

        String transfer = "PPP" + ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999);
        String plain = "PPP" + ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999);
        String receipt = "PZ" + ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999);
        // Gratis wskazuje artykuł z listy sklepu (nie nazwa): na minusie przeniesienie może być gratisem.
        insertProduct(storeId, "0000099007782", "GRATIS SPOŻYWKA MIX");
        String gratisArticle = JsonPath.read(send(owner, post(documentsUrl(storeId, "/gratis-articles")),
                        "{\"itm8\":\"99007782\"}")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.itm8").value("0000099007782"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        send(owner, post(documentsUrl(storeId, "/gratis-articles")), "{\"itm8\":\"0000099999999\"}")
                .andExpect(status().isNotFound());
        uploadDocuments(owner, storeId, documentReport(storeNumber,
                line("PPP", transfer, 2, "19", "0000099007782", "GRATIS SPOŻYWKA MIX           ", "-1", "-0.01"),
                line("PPP", transfer, 4, "214", "0000099037716", "MIODOWA MALINA 400G", "6", "65.94"),
                line("PPP", plain, 1, "214", "0000099037717", "MIOD Z PASTA TRUSKAWKA 400G", "6", "65.94"),
                line("PZ", receipt, 1, "214", "0000099037718", "MIOD WIEL JAB GRU SL 400G", "6", "65.94")))
                .andExpect(status().isCreated());

        String list = mvc.perform(get(documentsUrl(storeId, "/ppp")).cookie(owner))
                .andExpect(jsonPath("$.documents[?(@.number == '" + transfer + "')].gratisCandidate").value(true))
                .andExpect(jsonPath("$.documents[?(@.number == '" + plain + "')].gratisCandidate").value(false))
                .andReturn().getResponse().getContentAsString();
        String transferId = JsonPath.<List<String>>read(list, "$.documents[?(@.number == '" + transfer + "')].id").getFirst();
        String plainId = JsonPath.<List<String>>read(list, "$.documents[?(@.number == '" + plain + "')].id").getFirst();
        String receiptId = JsonPath.read(mvc.perform(get(documentsUrl(storeId, "/pz")).cookie(owner))
                .andReturn().getResponse().getContentAsString(), "$.documents[0].id");

        mvc.perform(get(documentsUrl(storeId, "/ppp/" + transferId)).cookie(owner))
                .andExpect(jsonPath("$.gratisAllowed").value(true))
                .andExpect(jsonPath("$.gratisCandidate").value(true))
                .andExpect(jsonPath("$.gratisOnPlus").value(false))
                .andExpect(jsonPath("$.gratisItm8s[0]").value("0000099007782"))
                .andExpect(jsonPath("$.gratis").value(nullValue()));

        // Bez artykułu z listy gratisów też można zarejestrować; przyjęcia towaru - nie.
        registerGratis(owner, storeId, "/ppp/" + plainId, imported).andExpect(status().isOk())
                .andExpect(jsonPath("$.gratis.supplierCode").value("214"));
        registerGratis(owner, storeId, "/pz/" + receiptId, imported).andExpect(status().isBadRequest());

        // Filtry listy: oznaczone jako gratis, nie, mogące być gratisem (artykuł z listy na minusie), ukryty zakres kwot (granice włącznie, w dowolnej kolejności).
        mvc.perform(get(documentsUrl(storeId, "/ppp")).param("gratis", "with").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].id").value(plainId));
        mvc.perform(get(documentsUrl(storeId, "/ppp")).param("gratis", "without").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].id").value(transferId));
        mvc.perform(get(documentsUrl(storeId, "/ppp")).param("gratis", "candidate").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].id").value(transferId));
        mvc.perform(get(documentsUrl(storeId, "/ppp")).param("hideValueOf", "sale")
                        .param("hideValueFrom", "66").param("hideValueTo", "65.94").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].id").value(transferId));
        mvc.perform(get(documentsUrl(storeId, "/ppp")).param("hideValueOf", "sale").param("hideValueTo", "65.93")
                        .cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].id").value(plainId));
        mvc.perform(get(documentsUrl(storeId, "/pz")).param("hideValueFrom", "-10").param("hideValueTo", "10")
                        .cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1));

        registerGratis(owner, storeId, "/ppp/" + transferId, imported)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gratis.supplierName").value("MAZURSKIE MIODY"))
                .andExpect(jsonPath("$.gratis.registeredBy").isNotEmpty())
                .andExpect(jsonPath("$.saleValueGross").value(65.93));
        mvc.perform(get(documentsUrl(storeId, "/ppp")).cookie(owner))
                .andExpect(jsonPath("$.documents[?(@.number == '" + transfer + "')].gratis.supplierCode").value("214"));

        // Zmiana dostawcy, cofnięcie i przywrócenie - wraca ostatni dostawca.
        registerGratis(owner, storeId, "/ppp/" + transferId, manual)
                .andExpect(jsonPath("$.gratis.supplierName").value("Przedstawiciel Lubuskie"));
        mvc.perform(delete(documentsUrl(storeId, "/ppp/" + transferId + "/gratis")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gratis").value(nullValue()));
        mvc.perform(delete(documentsUrl(storeId, "/ppp/" + transferId + "/gratis")).cookie(owner).with(csrf()))
                .andExpect(status().isNotFound());
        mvc.perform(post(documentsUrl(storeId, "/ppp/" + transferId + "/gratis/restore")).cookie(owner).with(csrf()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gratis.supplierName").value("Przedstawiciel Lubuskie"));
        mvc.perform(post(documentsUrl(storeId, "/ppp/" + transferId + "/gratis/restore")).cookie(owner).with(csrf()))
                .andExpect(status().isConflict());

        // Dostawca innego sklepu nie pasuje.
        String otherStoreNumber = storeNumber();
        String otherStore = createStore(owner, otherStoreNumber);
        String foreign = JsonPath.read(mvc.perform(post(suppliersUrl(otherStore)).cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON).content("{\"name\":\"Obcy\"}"))
                .andReturn().getResponse().getContentAsString(), "$.id");
        registerGratis(owner, storeId, "/ppp/" + transferId, foreign).andExpect(status().isBadRequest());

        // Artykuł z listy na plusie: coś nie tak, osobny filtr.
        String wrong = "PPP" + ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999);
        uploadDocuments(owner, storeId, documentReport(storeNumber,
                line("PPP", wrong, 1, "19", "0000099007782", "GRATIS SPOŻYWKA MIX", "1", "0.01")))
                .andExpect(status().isCreated());
        mvc.perform(get(documentsUrl(storeId, "/ppp")).param("gratis", "plus").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(1))
                .andExpect(jsonPath("$.documents[0].number").value(wrong))
                .andExpect(jsonPath("$.documents[0].gratisOnPlus").value(true))
                .andExpect(jsonPath("$.documents[0].gratisCandidate").value(false));

        // Usunięty z listy artykuł niczego już nie oznacza; ponowne dodanie przywraca.
        mvc.perform(delete(documentsUrl(storeId, "/gratis-articles/" + gratisArticle)).cookie(owner).with(csrf()))
                .andExpect(status().isNoContent());
        mvc.perform(get(documentsUrl(storeId, "/ppp")).param("gratis", "plus").cookie(owner))
                .andExpect(jsonPath("$.matchingCount").value(0));
        mvc.perform(get(documentsUrl(storeId, "/gratis-articles")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(0));
        send(owner, post(documentsUrl(storeId, "/gratis-articles")), "{\"itm8\":\"0000099007782\"}")
                .andExpect(status().isOk());
        mvc.perform(get(documentsUrl(storeId, "/gratis-articles")).cookie(owner))
                .andExpect(jsonPath("$.length()").value(1))
                .andExpect(jsonPath("$[0].name").value("GRATIS SPOŻYWKA MIX"));
    }

    private void insertProduct(String storeId, String itm8, String name) {
        String productImport = jdbc.queryForObject("""
                insert into product_imports (store_id, file_name, total_rows, created_count, updated_count,
                    unchanged_count, missing_count)
                values (?::uuid, 'test.xlsx', 1, 1, 0, 0, 0) returning id""", String.class, storeId);
        jdbc.update("""
                insert into products (store_id, itm8, ean, name, active, first_seen_import_id, last_seen_import_id)
                values (?::uuid, ?, ?, ?, true, ?::uuid, ?::uuid)""", storeId, itm8, "2000000000008", name, productImport,
                productImport);
    }

    private ResultActions registerGratis(Cookie owner, String storeId, String document, String supplierId)
            throws Exception {
        return mvc.perform(put(documentsUrl(storeId, document + "/gratis")).cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierId\":\"" + supplierId + "\",\"kind\":\"TRADE\"}"));
    }

    private ResultActions registerGratis(Cookie owner, String storeId, String document, String supplierId,
            String kind, String reportMonth) throws Exception {
        return mvc.perform(put(documentsUrl(storeId, document + "/gratis")).cookie(owner).with(csrf())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"supplierId\":\"" + supplierId + "\",\"kind\":\"" + kind + "\",\"reportMonth\":"
                        + (reportMonth != null ? "\"" + reportMonth + "\"" : "null") + "}"));
    }

    @Test
    void suggestsRecentSuppliersAndReportsGratisByMonthRegionAndKind() throws Exception {
        Cookie owner = login();
        String storeNumber = storeNumber();
        String storeId = createStore(owner, storeNumber);
        uploadSuppliers(owner, storeId, supplierReport(storeNumber, 2,
                supplier("214", "MAZURSKIE", "MAZURSKIE MIODY", "", "Bezpośr."),
                supplier("538", "SCAPR", "SCAPR POLSKA SP.Z.O.O.", "", "Baza")))
                .andExpect(status().isCreated());
        String suppliers = mvc.perform(get(suppliersUrl(storeId)).cookie(owner))
                .andReturn().getResponse().getContentAsString();
        String honey = JsonPath.<List<String>>read(suppliers, "$[?(@.code == '214')].id").getFirst();
        String base = JsonPath.<List<String>>read(suppliers, "$[?(@.code == '538')].id").getFirst();

        String transfer = "PPP" + ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999);
        String losses = "PPP" + ThreadLocalRandom.current().nextInt(1_000_000, 9_999_999);
        uploadDocuments(owner, storeId, documentReport(storeNumber,
                line("PZ", "PZ1" + transfer, 1, "538", "0000000151642", "KONCENTRAT 190G", "PUDLISZKI", "011605",
                        "10/10/2026", "10", "50"),
                line("PZ", "PZ2" + transfer, 1, "214", "0000099037716", "MIODOWA MALINA 400G", "", "140101",
                        "15/10/2026", "6", "40"),
                line("PPP", transfer, 1, "19", "0000099007782", "GRATIS SPOŻYWKA MIX", "", "010106", "21/10/2026",
                        "-1", "-0.01"),
                line("PPP", transfer, 2, "538", "0000000151642", "KONCENTRAT 190G", "PUDLISZKI", "011605",
                        "21/10/2026", "20", "100"),
                line("PPP", transfer, 3, "214", "0000099037716", "MIODOWA MALINA 400G", "", "140101", "21/10/2026",
                        "5", "50"),
                line("PPP", losses, 1, "538", "0000000151642", "KONCENTRAT 190G", "PUDLISZKI", "011605",
                        "21/10/2026", "6", "30"),
                // Likwidacja w październiku: straty, które pokrywają gratisy za pokrycie strat.
                line("PL", "PL" + transfer, 1, "538", "0000000151642", "KONCENTRAT 190G", "PUDLISZKI", "011605",
                        "22/10/2026", "-12", "60")))
                .andExpect(status().isCreated());
        String list = mvc.perform(get(documentsUrl(storeId, "/ppp")).cookie(owner))
                .andReturn().getResponse().getContentAsString();
        String transferId = JsonPath.<List<String>>read(list, "$.documents[?(@.number == '" + transfer + "')].id").getFirst();
        String lossesId = JsonPath.<List<String>>read(list, "$.documents[?(@.number == '" + losses + "')].id").getFirst();

        // Ostatni dostawcy artykułów z przyjęć, od najświeższej dostawy; baza z marką, bez pozycji GRATIS.
        mvc.perform(get(documentsUrl(storeId, "/ppp/" + transferId + "/gratis/supplier-suggestions")).cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].supplierCode").value("214"))
                .andExpect(jsonPath("$[0].supplierId").value(honey))
                .andExpect(jsonPath("$[0].supplierName").value("MAZURSKIE MIODY"))
                .andExpect(jsonPath("$[0].brand").value(nullValue()))
                .andExpect(jsonPath("$[1].supplierCode").value("538"))
                .andExpect(jsonPath("$[1].brand").value("PUDLISZKI"))
                .andExpect(jsonPath("$[1].productCount").value(1));

        // Miesiąc równy miesiącowi dokumentu nie jest zapisywany jako wybrany ręcznie.
        registerGratis(owner, storeId, "/ppp/" + transferId, honey, "TRADE", "2026-10")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gratis.kind").value("TRADE"))
                .andExpect(jsonPath("$.gratis.reportMonth").value(nullValue()))
                .andExpect(jsonPath("$.gratis.effectiveMonth").value("2026-10"));
        registerGratis(owner, storeId, "/ppp/" + lossesId, base, "LOSSES", "2026-09")
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.gratis.kind").value("LOSSES"))
                .andExpect(jsonPath("$.gratis.reportMonth").value("2026-09"))
                .andExpect(jsonPath("$.gratis.effectiveMonth").value("2026-09"));

        String report = "/api/stores/" + storeId + "/reports/gratis";
        mvc.perform(get(report).param("from", "2026-09").param("to", "2026-10").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.months.length()").value(2))
                .andExpect(jsonPath("$.months[0].label").value("Wrzesień 2026"))
                .andExpect(jsonPath("$.months[0].documentCount").value(1))
                .andExpect(jsonPath("$.months[0].regions.length()").value(1))
                .andExpect(jsonPath("$.months[0].regions[0].code").value("01"))
                .andExpect(jsonPath("$.months[0].regions[0].figures.lossValue").value(30))
                .andExpect(jsonPath("$.months[0].regions[0].figures.tradeValue").value(0))
                .andExpect(jsonPath("$.months[1].regions.length()").value(2))
                .andExpect(jsonPath("$.months[1].regions[0].figures.tradeValue").value(99.99))
                .andExpect(jsonPath("$.months[1].regions[1].code").value("14"))
                .andExpect(jsonPath("$.months[1].total.gratisValue").value(149.99))
                .andExpect(jsonPath("$.months[1].total.gratisPercent").value(nullValue()))
                .andExpect(jsonPath("$.summary.label").value("Wrzesień – październik 2026"))
                .andExpect(jsonPath("$.summary.documentCount").value(2))
                .andExpect(jsonPath("$.summary.total.tradeValue").value(149.99))
                .andExpect(jsonPath("$.summary.total.lossValue").value(30))
                // Gratis za straty (30 zł, rozliczony we wrześniu) pokrywa połowę likwidacji z okresu (60 zł brutto).
                .andExpect(jsonPath("$.months[0].total.liquidationValue").value(0))
                .andExpect(jsonPath("$.months[0].total.lossCoverPercent").value(nullValue()))
                .andExpect(jsonPath("$.months[1].total.liquidationValue").value(60))
                .andExpect(jsonPath("$.months[1].total.lossCoverPercent").value(0))
                .andExpect(jsonPath("$.months[1].regions[0].figures.liquidationValue").value(60))
                .andExpect(jsonPath("$.summary.total.liquidationValue").value(60))
                .andExpect(jsonPath("$.summary.total.lossCoverPercent").value(50))
                // Rejon 01 za cały okres: od kogo i ile, dostawcy od największej wartości, z dokumentami.
                .andExpect(jsonPath("$.summary.regions[0].suppliers.length()").value(2))
                .andExpect(jsonPath("$.summary.regions[0].suppliers[0].supplierId").value(honey))
                .andExpect(jsonPath("$.summary.regions[0].suppliers[0].code").value("214"))
                .andExpect(jsonPath("$.summary.regions[0].suppliers[0].tradeValue").value(99.99))
                .andExpect(jsonPath("$.summary.regions[0].suppliers[0].lossValue").value(0))
                .andExpect(jsonPath("$.summary.regions[0].suppliers[0].documents.length()").value(1))
                .andExpect(jsonPath("$.summary.regions[0].suppliers[0].documents[0].documentNumber").value(transfer))
                .andExpect(jsonPath("$.summary.regions[0].suppliers[0].documents[0].kind").value("TRADE"))
                .andExpect(jsonPath("$.summary.regions[0].suppliers[1].name").value("SCAPR POLSKA SP.Z.O.O."))
                .andExpect(jsonPath("$.summary.regions[0].suppliers[1].lossValue").value(30))
                .andExpect(jsonPath("$.months[0].regions[0].suppliers.length()").value(1))
                .andExpect(jsonPath("$.months[0].regions[0].suppliers[0].code").value("538"));

        // Sklepy obok siebie: te same sumy co w Razem raportu sklepu; sklep bez dokumentów ma zera.
        String emptyStore = createStore(owner, storeNumber());
        String own = "$.stores[?(@.storeId == '" + storeId + "')]";
        String empty = "$.stores[?(@.storeId == '" + emptyStore + "')]";
        mvc.perform(get(report + "/stores").param("from", "2026-09").param("to", "2026-10").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(jsonPath(own + ".documentCount").value(2))
                .andExpect(jsonPath(own + ".figures.tradeValue").value(149.99))
                .andExpect(jsonPath(own + ".figures.lossValue").value(30.0))
                .andExpect(jsonPath(own + ".figures.liquidationValue").value(60.0))
                .andExpect(jsonPath(own + ".figures.lossCoverPercent").value(50.0))
                .andExpect(jsonPath(empty + ".documentCount").value(0))
                .andExpect(jsonPath(empty + ".figures.lossCoverPercent").value(hasItem(nullValue())));
        mvc.perform(get(report + "/stores").param("from", "2025-12").param("to", "2026-01").cookie(owner))
                .andExpect(status().isBadRequest());

        // Jeden miesiąc: bez podsumowania. Cofnięty gratis znika z raportu.
        mvc.perform(delete(documentsUrl(storeId, "/ppp/" + lossesId + "/gratis")).cookie(owner).with(csrf()))
                .andExpect(status().isOk());
        mvc.perform(get(report).param("from", "2026-09").param("to", "2026-09").cookie(owner))
                .andExpect(jsonPath("$.summary").value(nullValue()))
                .andExpect(jsonPath("$.months[0].regions.length()").value(0));

        mvc.perform(get(report).param("from", "2025-12").param("to", "2026-01").cookie(owner))
                .andExpect(status().isBadRequest());
        mvc.perform(get(report).param("from", "2026-10").param("to", "2026-09").cookie(owner))
                .andExpect(status().isBadRequest());
        String nextMonth = YearMonth.now(ZoneId.of("Europe/Warsaw")).plusMonths(1).toString();
        mvc.perform(get(report).param("from", "2026-01").param("to", nextMonth).cookie(owner))
                .andExpect(status().isBadRequest());

        byte[] pdf = mvc.perform(get(report + "/pdf").param("from", "2026-01").param("to", "2026-10").cookie(owner))
                .andExpect(status().isOk())
                .andExpect(content().contentType(MediaType.APPLICATION_PDF))
                .andReturn().getResponse().getContentAsByteArray();
        assertEquals("%PDF", new String(pdf, 0, 4, StandardCharsets.US_ASCII));
    }

    private ResultActions uploadSuppliers(Cookie owner, String storeId, byte[] file) throws Exception {
        return mvc.perform(multipart(supplierImportsUrl(storeId))
                .file(new MockMultipartFile("file", "nananna.xlsx", "application/octet-stream", file))
                .cookie(owner).with(csrf()));
    }

    private ResultActions uploadDocuments(Cookie owner, String storeId, byte[] file) throws Exception {
        return mvc.perform(multipart("/api/stores/" + storeId + "/imports/documents")
                .file(new MockMultipartFile("file", "Zeszyt2.xlsx", "application/octet-stream", file))
                .cookie(owner).with(csrf()));
    }

    private static String suppliersUrl(String storeId) {
        return "/api/stores/" + storeId + "/suppliers";
    }

    private static String supplierImportsUrl(String storeId) {
        return "/api/stores/" + storeId + "/imports/suppliers";
    }

    private static String documentsUrl(String storeId, String path) {
        return "/api/stores/" + storeId + "/documents" + path;
    }

    private static String storeNumber() {
        return String.valueOf(ThreadLocalRandom.current().nextInt(100_000, 999_999));
    }

    private String createStore(Cookie owner, String number) throws Exception {
        return createStore(owner, number, null);
    }

    private String createStore(Cookie owner, String number, String nip) throws Exception {
        String json = mvc.perform(post("/api/settings/stores").cookie(owner).with(csrf())
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"number\":\"" + number + "\",\"name\":\"Sklep gratisów\",\"active\":true"
                                + (nip != null ? ",\"nip\":\"" + nip + "\"" : "") + "}"))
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

    private static String[] supplier(String code, String keyword, String name, String name2, String origin) {
        return new String[] {code, keyword, name, "", "", name2, "8681704053", "UL. PRZEMYSŁOWA 40", "", "32765",
                "RZEZAWA", "11 - 11", "11 - ", origin};
    }

    /** Lista dostawców w układzie z prawdziwego pliku: nagłówek sklepu, data, tytuł, kolumny, wiersze i stopka. */
    private static byte[] supplierReport(String storeNumber, int declaredRows, String[]... suppliers) throws IOException {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"TRYTOMA  Sp. z o.o. - Numer punktu sprzedaży " + storeNumber});
        rows.add(new String[] {"Data : 25/10/2026  12:46:21"});
        rows.add(new String[] {"LISTA DOSTAWCÓW"});
        rows.add(new String[] {});
        rows.add(SUPPLIER_HEADER);
        rows.addAll(List.of(suppliers));
        rows.add(new String[] {});
        rows.add(new String[] {});
        rows.add(new String[] {"Ilość linii:  " + declaredRows});
        return workbook(rows);
    }

    private static String[] line(String type, String number, int lineNumber, String supplierCode, String itm8,
            String name, String quantity, String saleValue) {
        return new String[] {"010102", "MIODY", supplierCode, "DOSTAWCA " + supplierCode, "21/10/2026 00:00:00", type,
                number, "0", String.valueOf(lineNumber), itm8, "", name, "", "Sztuka", quantity, "0", "10.99", "10.99",
                type.equals("PZ") ? saleValue : "0", saleValue, saleValue, "5", "0", "0", "0%"};
    }

    private static String[] line(String type, String number, int lineNumber, String supplierCode, String itm8,
            String name, String brand, String nomenclature, String date, String quantity, String saleValue) {
        return new String[] {nomenclature, "NOMENKLATURA", supplierCode, "DOSTAWCA " + supplierCode,
                date + " 00:00:00", type, number, "0", String.valueOf(lineNumber), itm8, "", name, brand, "Sztuka",
                quantity, "0", "10.99", "10.99", type.equals("PZ") ? saleValue : "0", saleValue, saleValue, "5", "0",
                "0", "0%"};
    }

    private static byte[] documentReport(String storeNumber, String[]... lines) throws IOException {
        List<String[]> rows = new ArrayList<>();
        rows.add(new String[] {"sam. 24/10/2026 - 16:10:50                    " + lines.length + " linie"});
        rows.add(new String[] {"TRYTOMA  Sp. z o.o. - " + storeNumber});
        rows.add(new String[] {"Wybór danych : OD 20/10/2026 do 24/10/2026"});
        rows.add(new String[] {});
        rows.add(DOCUMENT_HEADER);
        rows.addAll(List.of(lines));
        rows.add(new String[] {"Razem:  "});
        return workbook(rows);
    }

    /** Minimalny skoroszyt .xlsx, wszystkie wartości jako teksty z tabeli współdzielonej. */
    private static byte[] workbook(List<String[]> rows) throws IOException {
        List<String> shared = new ArrayList<>();
        StringBuilder sheet = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\"><sheetData>");
        for (int r = 0; r < rows.size(); r++) {
            sheet.append("<row r=\"").append(r + 1).append("\">");
            String[] cells = rows.get(r);
            for (int c = 0; c < cells.length; c++) {
                sheet.append("<c r=\"").append(columnName(c)).append(r + 1).append("\" t=\"s\"><v>")
                        .append(shared.size()).append("</v></c>");
                shared.add(cells[c]);
            }
            sheet.append("</row>");
        }
        sheet.append("</sheetData></worksheet>");

        StringBuilder strings = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                + "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">");
        shared.forEach(s -> strings.append("<si><t xml:space=\"preserve\">").append(escape(s)).append("</t></si>"));
        strings.append("</sst>");

        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        try (ZipOutputStream zip = new ZipOutputStream(bytes)) {
            putEntry(zip, "xl/workbook.xml", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" "
                    + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">"
                    + "<sheets><sheet name=\"Mercalys\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>");
            putEntry(zip, "xl/_rels/workbook.xml.rels", "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
                    + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                    + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" Target=\"worksheets/sheet1.xml\"/>"
                    + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings\" Target=\"sharedStrings.xml\"/>"
                    + "</Relationships>");
            putEntry(zip, "xl/worksheets/sheet1.xml", sheet.toString());
            putEntry(zip, "xl/sharedStrings.xml", strings.toString());
        }
        return bytes.toByteArray();
    }

    private static String columnName(int index) {
        return index < 26 ? String.valueOf((char) ('A' + index))
                : String.valueOf((char) ('A' + index / 26 - 1)) + (char) ('A' + index % 26);
    }

    private static void putEntry(ZipOutputStream zip, String name, String content) throws IOException {
        zip.putNextEntry(new ZipEntry(name));
        zip.write(content.getBytes(StandardCharsets.UTF_8));
        zip.closeEntry();
    }

    private static String escape(String value) {
        return value.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }
}
