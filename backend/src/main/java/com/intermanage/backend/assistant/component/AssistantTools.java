package com.intermanage.backend.assistant.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.Normalizer;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Predicate;

import org.springframework.stereotype.Component;

import com.intermanage.backend.assistant.dto.AssistantArticle;
import com.intermanage.backend.assistant.dto.AssistantArticleProposal;
import com.intermanage.backend.assistant.dto.AssistantCodeProposal;
import com.intermanage.backend.assistant.dto.AssistantToolCall;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.PairEan;
import com.intermanage.backend.common.component.Percent;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.newarticle.service.NewArticleService;
import com.intermanage.backend.nomenclature.dto.NomenclatureOption;
import com.intermanage.backend.product.dto.ProductCodeLinkResponse;
import com.intermanage.backend.product.dto.ProductListItem;
import com.intermanage.backend.product.dto.ProductListPage;
import com.intermanage.backend.product.dto.ProductListRequest;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ProductCatalogService;
import com.intermanage.backend.product.service.ProductCodeLinkService;
import com.intermanage.backend.sales.dto.ArticleDeliveryResponse;
import com.intermanage.backend.sales.dto.ArticleRowsPage;
import com.intermanage.backend.sales.dto.SalesArticleResponse;
import com.intermanage.backend.sales.dto.SalesFigures;
import com.intermanage.backend.sales.dto.SalesHistoryDay;
import com.intermanage.backend.sales.dto.SalesHistoryResponse;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.sales.service.SalesReportService;
import com.intermanage.backend.store.dto.StoreSummary;
import com.intermanage.backend.store.entity.Store;

import tools.jackson.databind.JsonNode;

/**
 * Narzędzia asystenta: opis dla modelu (nazwa, opis, parametry) i wykonanie przez serwisy aplikacji. Każde narzędzie
 * ma warunek uprawnień w sklepie z adresu żądania (te same co w API raportów), więc model dostaje tylko narzędzia,
 * z których osoba może korzystać, a wywołanie innego kończy się błędem dla modelu. Sklep bierzemy z żądania; inny
 * sklep może podać model tylko przy wyszukiwaniu i karcie artykułu, spośród sklepów osoby i z jej uprawnieniami
 * w tamtym sklepie. Narzędzia niczego nie zapisują: dopięcie kodu to propozycja, którą zatwierdza osoba. Błąd narzędzia (zła data, brak artykułu) wraca do modelu jako {@code error}, żeby mógł
 * poprawić wywołanie albo powiedzieć, czego brakuje.
 */
@Component
public class AssistantTools {

    /** Najwięcej trafień wyszukiwarki kartoteki i nomenklatury podanych modelowi. */
    static final int SEARCH_LIMIT = 10;
    /** Najwięcej artykułów w zestawieniu najlepiej i najsłabiej sprzedających się. */
    static final int TOP_LIMIT = 30;
    /** Najwięcej wierszy rozbicia sprzedaży (dni, tygodnie, miesiące) i listy dostaw. */
    static final int ROWS_LIMIT = 62;
    /** Najwięcej trafień z jednego innego sklepu. */
    static final int OTHER_STORE_LIMIT = 5;
    /** Najwięcej propozycji dopięcia kodu przy jednej odpowiedzi. */
    static final int PROPOSAL_LIMIT = 4;
    private static final int ITM8_LENGTH = 13;
    private static final int DELIVERY_PAGE = 100;
    private static final int DELIVERY_PAGES = 20;

    private static final Predicate<AppUserPrincipal> STORE = principal -> true;
    private static final Predicate<AppUserPrincipal> ARTICLE_STATS = principal -> principal.isOwner()
            || principal.has("SALES:VIEW") || principal.has("INVENTORY:VIEW") || principal.has("DATA_ENTRY:VIEW");
    private static final Predicate<AppUserPrincipal> SALES = principal -> principal.isOwner()
            || principal.has("SALES:VIEW");

    /**
     * Wywołanie narzędzia: sklep i osoba z żądania, artykuły, o które pytano, ze stratami pytanych okresów (do kart
     * przy odpowiedzi), i opisy.
     */
    public static final class Context {

        private final UUID storeId;
        private final AppUserPrincipal principal;
        private final Map<AssistantArticles.Key, List<AssistantArticle.Loss>> articles = new LinkedHashMap<>();
        private final List<AssistantCodeProposal> proposals = new ArrayList<>();
        private final List<AssistantArticleProposal> newArticles = new ArrayList<>();
        private final List<AssistantToolCall> calls = new ArrayList<>();
        private List<StoreSummary> otherStores;

        public Context(UUID storeId, AppUserPrincipal principal) {
            this.storeId = storeId;
            this.principal = principal;
        }

        public Map<AssistantArticles.Key, List<AssistantArticle.Loss>> articles() {
            return articles;
        }

        /** Propozycje dopięcia kodu do zatwierdzenia przez osobę. */
        public List<AssistantCodeProposal> proposals() {
            return proposals;
        }

        /** Propozycje założenia kartoteki do zatwierdzenia przez osobę. */
        public List<AssistantArticleProposal> newArticles() {
            return newArticles;
        }

        private List<AssistantArticle.Loss> article(String itm8) {
            return articles.computeIfAbsent(new AssistantArticles.Key(storeId, itm8, null), key -> new ArrayList<>());
        }

        private void foreignArticle(StoreSummary store, String itm8) {
            articles.computeIfAbsent(new AssistantArticles.Key(store.id(), itm8,
                    new AssistantArticle.Store(store.number(), store.name())), key -> new ArrayList<>());
        }

        public List<AssistantToolCall> calls() {
            return calls;
        }
    }

    private record Tool(String name, String description, Map<String, Object> parameters,
            Predicate<AppUserPrincipal> allowed, Function<Call, Object> run) {
    }

    /** Argumenty wywołania z kontekstem; błąd argumentu to {@link ToolError}. */
    private record Call(JsonNode args, Context context) {

        String text(String name) {
            JsonNode value = args.path(name);
            return value.isNull() || value.isMissingNode() ? null : value.asString("").strip();
        }

        String required(String name) {
            String value = text(name);
            if (value == null || value.isEmpty()) {
                throw new ToolError("Brak parametru " + name);
            }
            return value;
        }

        boolean flag(String name) {
            return args.path(name).asBoolean(false);
        }

        LocalDate date(String name) {
            String value = required(name);
            try {
                return LocalDate.parse(value);
            } catch (DateTimeParseException e) {
                throw new ToolError("Data " + name + " musi mieć postać RRRR-MM-DD, jest: " + value);
            }
        }

        UUID storeId() {
            return context.storeId;
        }
    }

    private static final class ToolError extends RuntimeException {
        ToolError(String message) {
            super(message);
        }
    }

    private final ProductCatalogService catalog;
    private final ProductRepository products;
    private final SalesReportService salesReports;
    private final AssistantQueries queries;
    private final AssistantArticles articles;
    private final ProductCodeLinkService codeLinks;
    private final NewArticleService newArticles;
    private final List<Tool> tools;

    public AssistantTools(ProductCatalogService catalog, ProductRepository products, SalesReportService salesReports,
            AssistantQueries queries, AssistantArticles articles, ProductCodeLinkService codeLinks,
            NewArticleService newArticles) {
        this.catalog = catalog;
        this.products = products;
        this.salesReports = salesReports;
        this.queries = queries;
        this.articles = articles;
        this.codeLinks = codeLinks;
        this.newArticles = newArticles;
        this.tools = List.of(
                new Tool("find_articles",
                        "Szuka artykułów w kartotece sklepu po nazwie, marce, ITM8 albo EAN (każde słowo jako fragment, "
                                + "wszystkie muszą pasować). Nazwy w kartotece są skrócone, wielkimi literami, bez "
                                + "polskich znaków, np. \"MLEKO LOWICKIE UHT 3.2 1L\", \"BATON TWAR.MLEKO SKON.40G\": "
                                + "szukaj 1-3 charakterystycznymi słowami (marka, rodzaj). Gdy nic nie pasuje, narzędzie "
                                + "samo próbuje bez jednego słowa (pole searched). Zwraca do " + SEARCH_LIMIT
                                + " trafień (najpierw aktywne) i liczbę wszystkich.",
                        object(Map.of("query", string("1-3 słowa z nazwy, marka, ITM8 albo kod EAN")), "query"),
                        STORE, this::findArticles),
                new Tool("find_in_other_stores",
                        "Szuka artykułu w kartotekach innych sklepów, do których osoba ma dostęp, gdy w naszym sklepie "
                                + "go nie ma albo osoba pyta o inne sklepy. Zapytanie jak w find_articles. Zwraca do "
                                + OTHER_STORE_LIMIT + " trafień na sklep (stan, cena sprzedaży). Pole ourArticle = "
                                + "artykuł naszego sklepu z tym samym ITM8 albo EAN-em; porównaj nazwy, bo ITM8 bywa "
                                + "użyty drugi raz dla innego towaru.",
                        object(Map.of("query", string("1-3 słowa z nazwy, marka, ITM8 albo kod EAN")), "query"),
                        STORE, this::findInOtherStores),
                new Tool("check_code",
                        "Sprawdza kod EAN z opakowania: czy cyfry są poprawne, czy jest przypisany do artykułu "
                                + "w naszym sklepie (assignedTo), czy czeka na dopięcie (waitingLink), w których innych "
                                + "sklepach jest i pod jakim artykułem (otherStores, z ourArticle jak w "
                                + "find_in_other_stores), a gdy u nas go nie ma, artykuły z podobnymi kodami tego "
                                + "producenta (similarCodes: sharedDigits = wspólne pierwsze cyfry, codes = ile kodów "
                                + "ma artykuł; dużo kodów to zwykle MIX smaków).",
                        object(Map.of("ean", string("Kod EAN, same cyfry")), "ean"),
                        STORE, this::checkCode),
                new Tool("propose_code_link",
                        "Pokazuje pod odpowiedzią propozycję dopięcia kodu EAN z opakowania do artykułu naszego sklepu, "
                                + "z przyciskiem zatwierdzenia. Niczego nie zapisuje. Wywołaj, gdy osoba zgłasza, że "
                                + "towar się nie czyta, kod nie jest nigdzie przypisany, a artykuł pasuje (też MIX tej "
                                + "marki i gramatury). Przy wątpliwości osobne wywołanie dla każdego z najwyżej "
                                + PROPOSAL_LIMIT + " możliwych artykułów, najlepszy najpierw.",
                        object(Map.of("itm8", string("ITM8 artykułu naszego sklepu"),
                                "ean", string("Kod EAN z opakowania"),
                                "without_deposit", bool("Osoba napisała, że ten towar jest bez kaucji (kod dostanie "
                                        + "pustą kaucję, także przy artykule z kaucją)")), "itm8", "ean"),
                        STORE, this::proposeCodeLink),
                new Tool("propose_new_article",
                        "Pokazuje pod odpowiedzią propozycję założenia kartoteki towaru, którego nasz sklep nie ma, "
                                + "z przyciskiem otwierającym wypełniony formularz (kaucja albo PLU od razu). Niczego nie "
                                + "zapisuje. Wywołaj dopiero, gdy check_code i find_articles nic nie dały i żaden MIX nie "
                                + "pasuje. Wymaga kodu EAN z opakowania albo weighed = true.",
                        object(Map.of("product", string("Rodzaj towaru i odmiana bez marki, np. \"napój energetyczny "
                                        + "mango\""),
                                "brand", string("Marka z opakowania"),
                                "size", string("Gramatura albo pojemność i opakowanie, np. \"0,5 l puszka\""),
                                "ean", string("Kod EAN z opakowania; puste przy towarze na wagę"),
                                "weighed", bool("Towar sprzedawany na wagę (kod wagi i PLU)"),
                                "deposit", bool("Opakowanie z kaucją")), "product"),
                        STORE, this::proposeNewArticle),
                new Tool("article_details",
                        "Karta artykułu z kartoteki: nazwa, EAN, marka, stan, rotacja, cena sprzedaży brutto, cena "
                                + "zakupu netto, VAT, marża z cen, trwająca promocja, karton, nomenklatura, do tego "
                                + AssistantArticles.SUPPLIERS + " ostatnich dostawców, ostatnia gazetka i ostatnia "
                                + "promocja z kasy. Brak pola = brak takiej informacji. Z parametrem store karta "
                                + "artykułu z innego sklepu.",
                        object(Map.of("itm8", string("ITM8 artykułu (z find_articles) albo EAN"),
                                "store", string("Numer innego sklepu (z find_in_other_stores); puste = nasz sklep")),
                                "itm8"),
                        ARTICLE_STATS, this::articleDetails),
                new Tool("article_sales",
                        "Sprzedaż artykułu w okresie (najwyżej " + ReportPeriod.MAX_DAYS + " dni): ilość, sprzedaż "
                                + "brutto i netto, koszt zakupu FIFO, marża zł i % od sprzedaży brutto, średnia cena, "
                                + "straty (likwidacje) w zł i % sprzedaży brutto. group_by dzieli okres na dni, tygodnie albo "
                                + "miesiące.",
                        object(Map.of("itm8", string("ITM8 artykułu albo EAN"),
                                "from", string("Pierwszy dzień, RRRR-MM-DD"),
                                "to", string("Ostatni dzień włącznie, RRRR-MM-DD"),
                                "group_by", enumOf("Rozbicie okresu (domyślnie none)", "none", "day", "week", "month")),
                                "itm8", "from", "to"),
                        ARTICLE_STATS, this::articleSales),
                new Tool("article_purchases",
                        "Zakupy artykułu w okresie z przyjęć PZ (po korektach): liczba dostaw, ilość, wartość zakupu "
                                + "netto, średnia cena zakupu i lista dostaw (data, numer, dostawca, ilość, cena).",
                        object(Map.of("itm8", string("ITM8 artykułu albo EAN"),
                                "from", string("Pierwszy dzień, RRRR-MM-DD"),
                                "to", string("Ostatni dzień włącznie, RRRR-MM-DD")), "itm8", "from", "to"),
                        ARTICLE_STATS, this::articlePurchases),
                new Tool("find_nomenclature",
                        "Szuka pozycji nomenklatury sklepu (rejon = 2 cyfry, rodzina = 4, podrodzina = 6) po nazwie "
                                + "albo kodzie, np. \"nabiał\", \"pieczywo\", \"0101\".",
                        object(Map.of("query", string("Fragment nazwy albo kod")), "query"),
                        STORE, this::findNomenclature),
                new Tool("group_sales",
                        "Sprzedaż całego sklepu albo pozycji nomenklatury w okresie (najwyżej " + ReportPeriod.MAX_DAYS
                                + " dni): ilość, sprzedaż brutto i netto, koszt FIFO, marża zł i %, straty. Bez "
                                + "nomenclature = cały sklep. group_by jak w article_sales.",
                        object(Map.of("nomenclature", string("Kod rejonu, rodziny albo podrodziny; puste = cały sklep"),
                                "from", string("Pierwszy dzień, RRRR-MM-DD"),
                                "to", string("Ostatni dzień włącznie, RRRR-MM-DD"),
                                "group_by", enumOf("Rozbicie okresu (domyślnie none)", "none", "day", "week", "month")),
                                "from", "to"),
                        SALES, this::groupSales),
                new Tool("top_articles",
                        "Artykuły z największą (albo najmniejszą) sprzedażą w okresie w całym sklepie albo pozycji "
                                + "nomenklatury, wg wybranej miary. Do " + TOP_LIMIT + " artykułów.",
                        object(Map.of("nomenclature", string("Kod rejonu, rodziny albo podrodziny; puste = cały sklep"),
                                "from", string("Pierwszy dzień, RRRR-MM-DD"),
                                "to", string("Ostatni dzień włącznie, RRRR-MM-DD"),
                                "measure", enumOf("Miara (domyślnie gross)", "gross", "quantity", "margin",
                                        "margin_percent"),
                                "order", enumOf("desc = największe (domyślnie), asc = najmniejsze", "desc", "asc"),
                                "limit", Map.of("type", "integer", "description", "Ile artykułów, 1-" + TOP_LIMIT)),
                                "from", "to"),
                        SALES, this::topArticles));
    }

    /** Opisy narzędzi dla modelu (format {@code functionDeclarations}), tylko dostępne osobie. */
    public List<Map<String, Object>> declarations(AppUserPrincipal principal) {
        return tools.stream()
                .filter(tool -> tool.allowed().test(principal))
                .map(tool -> Map.<String, Object>of("name", tool.name(), "description", tool.description(),
                        "parameters", tool.parameters()))
                .toList();
    }

    /** Wykonanie narzędzia; wynik albo {@code error} trafia do modelu jako odpowiedź funkcji. */
    public Map<String, Object> run(String name, JsonNode args, Context context) {
        Tool tool = tools.stream().filter(candidate -> candidate.name().equals(name)).findFirst().orElse(null);
        if (tool == null) {
            return Map.of("error", "Nie ma narzędzia " + name);
        }
        if (!tool.allowed().test(context.principal)) {
            return Map.of("error", "Ta osoba nie ma uprawnień do tych danych w tym sklepie");
        }
        try {
            return Map.of("result", tool.run().apply(new Call(args, context)));
        } catch (ToolError | ApiException e) {
            return Map.of("error", e.getMessage());
        }
    }

    // --- narzędzia ---

    /** Trafienia i zapytanie, które je dało (po poluzowaniu krótsze niż podane). */
    private record Found(String searched, ProductListPage page) {
    }

    private Object findArticles(Call call) {
        String query = call.required("query");
        call.context.calls.add(new AssistantToolCall("find_articles", "Szukanie w kartotece: „" + query + "”"));
        Found found = searchRelaxed(call.storeId(), catalogQuery(query));
        List<Map<String, Object>> items = found.page().items().stream().limit(SEARCH_LIMIT)
                .map(AssistantTools::listItem).toList();
        return fields("searched", found.searched(), "total", found.page().total(), "items", items);
    }

    private Found searchRelaxed(UUID storeId, String query) {
        String used = query;
        ProductListPage page = search(storeId, used);
        if (page.total() == 0) {
            // Pytanie ma zwykle więcej słów niż nazwa w kartotece („mleko Łowickie 3,2” przy „MLEKO LOWICKIE UHT
            // 3.2 1L” pasuje bez „3,2” zapisanego inaczej): po kolei bez jednego słowa, najwęższe trafienie wygrywa.
            List<String> words = List.of(used.split(" "));
            for (int skip = 0; skip < words.size() && words.size() > 1; skip++) {
                List<String> rest = new ArrayList<>(words);
                rest.remove(skip);
                String candidate = String.join(" ", rest);
                ProductListPage found = search(storeId, candidate);
                if (found.total() > 0 && (page.total() == 0 || found.total() < page.total())) {
                    page = found;
                    used = candidate;
                }
            }
        }
        return new Found(used, page);
    }

    private Object findInOtherStores(Call call) {
        String query = call.required("query");
        List<StoreSummary> stores = otherStores(call);
        call.context.calls.add(new AssistantToolCall("find_in_other_stores",
                "Szukanie w innych sklepach: „" + query + "”"));
        if (stores.isEmpty()) {
            throw new ToolError("Ta osoba nie ma dostępu do innych sklepów");
        }
        String used = catalogQuery(query);
        List<Map<String, Object>> result = new ArrayList<>();
        for (StoreSummary store : stores) {
            ProductListPage page = search(store.id(), used);
            if (page.total() > 0) {
                result.add(foreignItems(call, store, used, page));
            }
        }
        // Luźniejsze szukanie (bez jednego słowa) dopiero, gdy żaden sklep nie ma dokładnego trafienia.
        for (StoreSummary store : result.isEmpty() ? stores : List.<StoreSummary>of()) {
            Found found = searchRelaxed(store.id(), used);
            if (found.page().total() > 0) {
                result.add(foreignItems(call, store, found.searched(), found.page()));
            }
        }
        return fields("checkedStores", stores.stream().map(AssistantTools::label).toList(), "found", result);
    }

    private Map<String, Object> foreignItems(Call call, StoreSummary store, String searched, ProductListPage page) {
        List<ProductListItem> items = page.items().stream().limit(OTHER_STORE_LIMIT).toList();
        Map<String, Map<String, Object>> ours = ourArticles(call, items);
        return fields("store", store.number(), "storeName", store.name(), "searched", searched, "total", page.total(),
                "items", items.stream().map(item -> {
                    Map<String, Object> row = listItem(item);
                    if (ours.containsKey(item.itm8())) {
                        row.put("ourArticle", ours.get(item.itm8()));
                    }
                    return row;
                }).toList());
    }

    /**
     * Artykuły naszego sklepu odpowiadające artykułom innego: po oficjalnym EAN-ie, a bez niego po krajowym ITM8 (lokalny
     * {@code 99…} jest w każdym sklepie innym towarem). Klucz: ITM8 w innym sklepie.
     */
    private Map<String, Map<String, Object>> ourArticles(Call call, List<ProductListItem> items) {
        List<String> eans = items.stream().map(ProductListItem::ean).filter(ean -> PairEan.of(ean) != null).toList();
        Map<String, Product> byEan = new LinkedHashMap<>();
        if (!eans.isEmpty()) {
            products.findByStoreIdAndEanIn(call.storeId(), eans)
                    .forEach(product -> byEan.putIfAbsent(product.getEan(), product));
        }
        Map<String, Product> byItm8 = new LinkedHashMap<>();
        products.findByStoreIdAndItm8In(call.storeId(),
                items.stream().map(ProductListItem::itm8).filter(itm8 -> !isLocal(itm8)).toList())
                .forEach(product -> byItm8.put(product.getItm8(), product));
        Map<String, Map<String, Object>> result = new LinkedHashMap<>();
        for (ProductListItem item : items) {
            Product product = item.ean() != null && byEan.containsKey(item.ean()) ? byEan.get(item.ean())
                    : byItm8.get(item.itm8());
            if (product != null) {
                result.put(item.itm8(), fields("itm8", product.getItm8(), "ean", product.getEan(), "name",
                        product.getName(), "brand", product.getBrand(), "active", product.getActive()));
            }
        }
        return result;
    }

    private static boolean isLocal(String itm8) {
        return itm8.replaceFirst("^0+", "").startsWith("99");
    }

    private Object checkCode(Call call) {
        String raw = call.required("ean");
        call.context.calls.add(new AssistantToolCall("check_code", "Sprawdzenie kodu " + raw));
        String ean = ProductCodeLinkService.normalize(raw);
        if (!ProductCodeLinkService.isOfficial(ean)) {
            return fields("ean", ean, "storeCode", true, "info", "Kod wagi albo sklepu (od 2): w środku może być waga "
                    + "lub cena, w każdym sklepie znaczy co innego i nie dopina się go. Szukaj artykułu po nazwie.");
        }
        List<ProductCodeLinkService.CodeOwner> owners = codeLinks.owners(call.storeId(), ean);
        List<Map<String, Object>> elsewhere = new ArrayList<>();
        for (StoreSummary store : otherStores(call)) {
            ProductListPage page = search(store.id(), ean);
            if (page.total() > 0) {
                elsewhere.add(foreignItems(call, store, ean, page));
            }
        }
        ProductCodeLinkResponse link = codeLinks.byEans(call.storeId(), List.of(ean)).get(ean);
        return fields("ean", ean, "assignedTo", owners, "waitingLink",
                link == null || link.status() == ProductCodeLinkResponse.Status.DONE ? null
                        : fields("itm8", link.itm8(), "name", link.name()),
                "otherStores", elsewhere,
                "similarCodes", owners.isEmpty() ? codeLinks.similar(call.storeId(), ean) : null);
    }

    private Object proposeCodeLink(Call call) {
        String ean = ProductCodeLinkService.normalize(call.required("ean"));
        Product product = codeLinks.check(call.storeId(), itm8(call), ean);
        boolean noDeposit = call.flag("without_deposit");
        boolean hasDeposit = product.getDepositCode() != null && product.getDepositCode() > 0;
        List<AssistantCodeProposal> proposals = call.context.proposals;
        boolean repeated = proposals.stream()
                .anyMatch(proposal -> proposal.itm8().equals(product.getItm8()) && proposal.ean().equals(ean));
        if (!repeated) {
            if (proposals.size() >= PROPOSAL_LIMIT) {
                throw new ToolError("Jest już " + PROPOSAL_LIMIT + " propozycji, więcej nie pokazujemy");
            }
            proposals.add(new AssistantCodeProposal(product.getItm8(), product.getName(), product.getBrand(), ean,
                    noDeposit, null));
            call.context.calls.add(new AssistantToolCall("propose_code_link",
                    "Propozycja: kod " + ean + " do artykułu " + product.getName()
                            + (noDeposit ? " (bez kaucji)" : "")));
        }
        return fields("shown", true, "itm8", product.getItm8(), "name", product.getName(), "ean", ean,
                "articleHasDeposit", hasDeposit, "withoutDeposit", noDeposit);
    }

    private Object proposeNewArticle(Call call) {
        boolean weighed = call.flag("weighed");
        String raw = call.text("ean");
        String ean = weighed || raw == null || raw.isEmpty() ? null : ProductCodeLinkService.normalize(raw);
        if (ean == null && !weighed) {
            throw new ToolError("Bez kodu EAN nie da się założyć towaru na sztuki: poproś o zdjęcie kodu albo cyfry");
        }
        if (ean != null && !ProductCodeLinkService.isOfficial(ean)) {
            throw new ToolError("Kod " + ean + " to kod wagi albo sklepu: towar na wagę zgłoś z weighed = true");
        }
        if (ean != null) {
            newArticles.requireNew(call.storeId(), ean);
        }
        String name = cut(call.required("product"), 200);
        List<AssistantArticleProposal> proposals = call.context.newArticles;
        if (proposals.stream().noneMatch(proposal -> ean != null ? ean.equals(proposal.ean())
                : proposal.name().equalsIgnoreCase(name))) {
            if (proposals.size() >= PROPOSAL_LIMIT) {
                throw new ToolError("Jest już " + PROPOSAL_LIMIT + " propozycji, więcej nie pokazujemy");
            }
            proposals.add(new AssistantArticleProposal(UUID.randomUUID(), ean, name, cut(call.text("brand"), 100),
                    cut(call.text("size"), 100), weighed, call.flag("deposit"), null));
            call.context.calls.add(new AssistantToolCall("propose_new_article", "Propozycja nowej kartoteki: " + name));
        }
        return fields("shown", true, "name", name, "ean", ean);
    }

    /** Pusty tekst = brak. */
    private static String cut(String value, int max) {
        return value == null || value.isBlank() ? null : value.length() > max ? value.substring(0, max).strip() : value;
    }

    private List<StoreSummary> otherStores(Call call) {
        if (call.context.otherStores == null) {
            call.context.otherStores = queries.otherStores(call.context.principal.getId(), call.storeId());
        }
        return call.context.otherStores;
    }

    private static String label(StoreSummary store) {
        return store.number() + " " + store.name();
    }

    private ProductListPage search(UUID storeId, String query) {
        return catalog.list(storeId,
                new ProductListRequest(query, 0, null, null, null, null, null, null, null, null, null));
    }

    /**
     * Zapytanie jak nazwy w kartotece: wielkie litery bez polskich znaków, przecinek dziesiętny jako kropka
     * („Łowickie 3,2” → „LOWICKIE 3.2”).
     */
    static String catalogQuery(String query) {
        return plain(query).toUpperCase(Locale.ROOT).replaceAll("(\\d),(\\d)", "$1.$2").replaceAll("\\s+", " ");
    }

    private static Map<String, Object> listItem(ProductListItem item) {
        return fields("itm8", item.itm8(), "ean", item.ean(), "name", item.name(), "brand", item.brand(),
                "stock", item.stock(), "salePrice", item.salePrice(), "promoPrice", item.promoPrice(),
                "active", item.active());
    }

    private Object articleDetails(Call call) {
        StoreSummary other = otherStore(call);
        UUID storeId = other == null ? call.storeId() : other.id();
        String itm8 = itm8(storeId, call.required("itm8"));
        SalesArticleResponse article = salesReports.article(storeId, itm8);
        AssistantArticles.Facts facts = articles.facts(storeId, article);
        if (other == null) {
            call.context.article(itm8);
        } else {
            call.context.foreignArticle(other, itm8);
        }
        call.context.calls.add(new AssistantToolCall("article_details", "Karta artykułu " + article.name()
                + (other == null ? "" : " w sklepie " + label(other))));
        String nomenclature = String.join(" › ", article.nomenclaturePath().stream()
                .map(option -> option.code() + " " + option.name()).toList());
        return fields("store", other == null ? null : label(other),
                "itm8", article.itm8(), "ean", article.ean(), "name", article.name(), "brand", article.brand(),
                "unit", article.unit(), "active", article.active(),
                "stock", article.stock(), "rotation", article.rotation(), "caseSize", facts.caseSize(),
                "salePriceGross", article.salePrice(), "purchasePriceNet", article.purchasePrice(),
                "vatPercent", article.vatPercent(),
                "marginPercent", AssistantArticles.marginPercent(article),
                "promoPrice", article.promoPrice(), "promoFrom", article.promoFrom(), "promoTo", article.promoTo(),
                "lastSuppliers", facts.suppliers().isEmpty() ? null : facts.suppliers(),
                "lastLeafletPromotion", facts.leafletPromotion(), "lastTillPromotion", facts.tillPromotion(),
                "cadencier", article.cadencier(), "nomenclature", nomenclature,
                "catalogReportFrom", article.reportGeneratedAt());
    }

    /** Inny sklep z argumentu {@code store}; pusty = sklep rozmowy. Karta wymaga w nim uprawnienia do kart. */
    private StoreSummary otherStore(Call call) {
        String number = call.text("store");
        if (number == null || number.isBlank()) {
            return null;
        }
        StoreSummary store = otherStores(call).stream().filter(one -> Store.sameNumber(one.number(), number))
                .findFirst().orElse(null);
        if (store == null) {
            throw new ToolError("Nie ma innego sklepu o numerze " + number
                    + ", do którego ta osoba ma dostęp (nasz sklep: bez parametru store)");
        }
        if (!ARTICLE_STATS.test(call.context.principal.forStore(store.id()))) {
            throw new ToolError("Ta osoba nie ma uprawnień do kart artykułów w sklepie " + label(store)
                    + "; zostają dane z find_in_other_stores");
        }
        return store;
    }

    private Object articleSales(Call call) {
        String itm8 = itm8(call);
        LocalDate from = call.date("from");
        LocalDate to = call.date("to");
        String groupBy = call.text("group_by");
        SalesHistoryResponse history = history(call, from, to, itm8, null);
        rememberLosses(call, itm8, history);
        call.context.calls.add(new AssistantToolCall("article_sales",
                "Sprzedaż artykułu " + name(call, itm8) + " " + period(from, to)));
        Map<String, Object> result = figures(history.total(), history.lossValue());
        result.put("from", from);
        result.put("to", to);
        result.put("daysWithSales", history.days().stream()
                .filter(day -> day.figures().quantity().signum() != 0).count());
        BigDecimal quantity = history.total().quantity();
        if (quantity.signum() != 0) {
            result.put("averagePriceGross",
                    history.total().saleValueGross().divide(quantity, 2, RoundingMode.HALF_UP));
        }
        breakdown(history, groupBy).ifPresent(rows -> result.put("breakdown", rows));
        return result;
    }

    private Object articlePurchases(Call call) {
        String itm8 = itm8(call);
        LocalDate from = call.date("from");
        LocalDate to = call.date("to");
        rememberLosses(call, itm8, history(call, from, to, itm8, null));
        call.context.calls.add(new AssistantToolCall("article_purchases",
                "Zakupy (przyjęcia PZ) artykułu " + name(call, itm8) + " " + period(from, to)));
        List<ArticleDeliveryResponse> found = new ArrayList<>();
        // Dostawy od najnowszej: strony do pierwszej starszej niż początek okresu.
        pages:
        for (int page = 0; page < DELIVERY_PAGES; page++) {
            ArticleRowsPage<ArticleDeliveryResponse> rows = salesReports.deliveryPage(call.storeId(), itm8, null,
                    "date", true, page * DELIVERY_PAGE, DELIVERY_PAGE);
            for (ArticleDeliveryResponse delivery : rows.items()) {
                LocalDate day = delivery.documentDate().toLocalDate();
                if (day.isBefore(from)) {
                    break pages;
                }
                if (!day.isAfter(to)) {
                    found.add(delivery);
                }
            }
            if (rows.items().size() < DELIVERY_PAGE) {
                break;
            }
        }
        BigDecimal quantity = found.stream().map(ArticleDeliveryResponse::quantity).reduce(BigDecimal.ZERO,
                BigDecimal::add);
        BigDecimal value = found.stream().map(ArticleDeliveryResponse::purchaseValue).reduce(BigDecimal.ZERO,
                BigDecimal::add);
        Map<String, Object> result = fields("from", from, "to", to, "deliveries", found.size(),
                "quantity", quantity, "purchaseValueNet", value.setScale(2, RoundingMode.HALF_UP));
        if (quantity.signum() != 0) {
            result.put("averagePurchasePriceNet", value.divide(quantity, 4, RoundingMode.HALF_UP));
        }
        result.put("list", found.stream().limit(ROWS_LIMIT)
                .map(delivery -> fields("date", delivery.documentDate().toLocalDate(),
                        "number", delivery.documentNumber(), "supplier", delivery.supplierName(),
                        "supplierCode", delivery.supplierCode(), "quantity", delivery.quantity(),
                        "purchasePriceNet", delivery.purchasePrice(), "valueNet", delivery.purchaseValue(),
                        "corrected", delivery.corrected()))
                .toList());
        if (found.size() > ROWS_LIMIT) {
            result.put("listTruncated", true);
        }
        return result;
    }

    private Object findNomenclature(Call call) {
        String query = call.required("query");
        String needle = plain(query);
        call.context.calls.add(new AssistantToolCall("find_nomenclature", "Szukanie w nomenklaturze: „" + query + "”"));
        List<NomenclatureOption> all = salesReports.nomenclatures(call.storeId());
        return all.stream()
                .filter(option -> option.code().startsWith(query.replaceAll("\\s", ""))
                        || plain(option.name()).contains(needle))
                .sorted(Comparator.comparing((NomenclatureOption option) -> option.code().length())
                        .thenComparing(NomenclatureOption::code))
                .limit(SEARCH_LIMIT * 2L)
                .map(option -> fields("code", option.code(), "name", option.name(),
                        "level", switch (option.code().length()) {
                            case 2 -> "rejon";
                            case 4 -> "rodzina";
                            default -> "podrodzina";
                        }))
                .toList();
    }

    private Object groupSales(Call call) {
        String code = nomenclature(call);
        LocalDate from = call.date("from");
        LocalDate to = call.date("to");
        SalesHistoryResponse history = history(call, from, to, null, code);
        call.context.calls.add(new AssistantToolCall("group_sales",
                (code == null ? "Sprzedaż sklepu " : "Sprzedaż nomenklatury " + code + " ") + period(from, to)));
        Map<String, Object> result = figures(history.total(), history.lossValue());
        result.put("from", from);
        result.put("to", to);
        breakdown(history, call.text("group_by")).ifPresent(rows -> result.put("breakdown", rows));
        return result;
    }

    private Object topArticles(Call call) {
        String code = nomenclature(call);
        LocalDate from = call.date("from");
        LocalDate to = call.date("to");
        check(from, to);
        String measure = call.text("measure") == null ? "gross" : call.text("measure");
        boolean ascending = "asc".equals(call.text("order"));
        int limit = Math.clamp(call.args.path("limit").asInt(10), 1, TOP_LIMIT);
        Function<SaleRepository.ArticleSales, BigDecimal> key = switch (measure) {
            case "quantity" -> SaleRepository.ArticleSales::getQuantity;
            case "margin" -> SaleRepository.ArticleSales::getMarginValue;
            case "margin_percent" -> row -> Percent.of(row.getMarginValue(), row.getSaleValueGross());
            default -> SaleRepository.ArticleSales::getSaleValueGross;
        };
        Comparator<SaleRepository.ArticleSales> order = Comparator.comparing(key,
                Comparator.nullsLast(Comparator.<BigDecimal>naturalOrder()));
        call.context.calls.add(new AssistantToolCall("top_articles",
                (ascending ? "Najsłabsze" : "Najlepsze") + " artykuły " + (code == null ? "sklepu" : code) + " "
                        + period(from, to)));
        List<SaleRepository.ArticleSales> rows = queries.articleSales(call.storeId(), from, to,
                code == null ? "" : code);
        return rows.stream()
                // Marża % tylko ze sprzedażą: przy zerze procent nic nie mówi.
                .filter(row -> !"margin_percent".equals(measure) || row.getSaleValueGross().signum() > 0)
                .sorted(ascending ? order : Comparator.nullsLast(order.reversed()))
                .limit(limit)
                .map(row -> {
                    Map<String, Object> item = fields("itm8", row.getItm8(), "name", row.getName(),
                            "ean", row.getEan(), "brand", row.getBrand());
                    item.putAll(figures(new SalesFigures(row.getQuantity(), row.getCostValue(),
                            row.getSaleValueGross(), row.getSaleValueNet(), row.getMarginValue()), null));
                    return item;
                })
                .toList();
    }

    // --- pomocnicze ---

    private SalesHistoryResponse history(Call call, LocalDate from, LocalDate to, String itm8, String code) {
        check(from, to);
        return salesReports.history(call.storeId(), from, to, itm8, code, false, null);
    }

    /** Straty pytanego okresu na kartę artykułu; okres bez strat i powtórzony niczego nie dodaje. */
    private static void rememberLosses(Call call, String itm8, SalesHistoryResponse history) {
        List<AssistantArticle.Loss> losses = call.context.article(itm8);
        if (history.lossValue().signum() > 0 && losses.stream().noneMatch(
                loss -> loss.from().equals(history.from()) && loss.to().equals(history.to()))) {
            losses.add(new AssistantArticle.Loss(history.from(), history.to(), money(history.lossValue()),
                    Percent.of(history.lossValue(), history.total().saleValueGross())));
        }
    }

    private static void check(LocalDate from, LocalDate to) {
        if (to.isBefore(from)) {
            throw new ToolError("Data to jest wcześniejsza niż from");
        }
        if (from.plusDays(ReportPeriod.MAX_DAYS).isBefore(to.plusDays(1))) {
            throw new ToolError("Okres może mieć najwyżej " + ReportPeriod.MAX_DAYS
                    + " dni; podziel pytanie na krótsze okresy");
        }
    }

    /** Kod nomenklatury z argumentu (same cyfry, 2, 4 albo 6); pusty = cały sklep. */
    private static String nomenclature(Call call) {
        String value = call.text("nomenclature");
        if (value == null || value.isBlank()) {
            return null;
        }
        String code = value.replaceAll("\\s", "");
        if (!code.matches("\\d{2}|\\d{4}|\\d{6}")) {
            throw new ToolError("Kod nomenklatury to 2, 4 albo 6 cyfr; nazwę zamień kodem przez find_nomenclature");
        }
        return code;
    }

    /**
     * ITM8 artykułu z argumentu: ITM8 z kartoteki (krótki dopełniony zerami do 13 cyfr) albo kod, który w kartotece
     * daje dokładnie jeden artykuł (np. EAN).
     */
    private String itm8(Call call) {
        return itm8(call.storeId(), call.required("itm8"));
    }

    private String itm8(UUID storeId, String value) {
        String code = value.replaceAll("\\s", "");
        if (code.matches("\\d{1,13}")) {
            String padded = "0".repeat(ITM8_LENGTH - code.length()) + code;
            if (products.findByStoreIdAndItm8(storeId, padded).isPresent()) {
                return padded;
            }
        }
        ProductListPage page = search(storeId, code);
        if (page.total() == 1) {
            return page.items().getFirst().itm8();
        }
        throw new ToolError(page.total() == 0 ? "W kartotece nie ma artykułu " + code
                : "Kod " + code + " pasuje do " + page.total() + " artykułów; wybierz ITM8 przez find_articles");
    }

    private String name(Call call, String itm8) {
        return products.findByStoreIdAndItm8(call.storeId(), itm8).map(product -> product.getName()).orElse(itm8);
    }

    private static String period(LocalDate from, LocalDate to) {
        return from.equals(to) ? String.valueOf(from) : from + " – " + to;
    }

    /** Sumy sprzedaży z marżą % od sprzedaży brutto (jak w całym programie) i stratami. */
    private static Map<String, Object> figures(SalesFigures total, BigDecimal losses) {
        Map<String, Object> result = fields("quantity", total.quantity(),
                "saleGross", money(total.saleValueGross()), "saleNet", money(total.saleValueNet()),
                "purchaseCostFifo", money(total.costValue()), "marginValue", money(total.marginValue()),
                "marginPercent", Percent.of(total.marginValue(), total.saleValueGross()));
        if (losses != null) {
            result.put("lossesPurchaseValue", money(losses));
            BigDecimal percent = Percent.of(losses, total.saleValueGross());
            if (percent != null) {
                result.put("lossesPercentOfSaleGross", percent);
            }
        }
        return result;
    }

    private static java.util.Optional<List<Map<String, Object>>> breakdown(SalesHistoryResponse history,
            String groupBy) {
        if (groupBy == null || "none".equals(groupBy)) {
            return java.util.Optional.empty();
        }
        Map<LocalDate, SalesFigures> sums = new LinkedHashMap<>();
        Map<LocalDate, BigDecimal> losses = new LinkedHashMap<>();
        for (SalesHistoryDay day : history.days()) {
            LocalDate key = switch (groupBy) {
                case "week" -> day.date().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
                case "month" -> day.date().withDayOfMonth(1);
                default -> day.date();
            };
            sums.merge(key, day.figures(), SalesFigures::plus);
            losses.merge(key, day.lossValue(), BigDecimal::add);
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        sums.forEach((start, figures) -> {
            if (rows.size() < ROWS_LIMIT) {
                Map<String, Object> row = fields("periodStart", start);
                row.putAll(figures(figures, losses.get(start)));
                rows.add(row);
            }
        });
        return java.util.Optional.of(rows);
    }

    private static BigDecimal money(BigDecimal value) {
        return value == null ? null : value.setScale(2, RoundingMode.HALF_UP);
    }

    private static String plain(String text) {
        return Normalizer.normalize(text, Normalizer.Form.NFD).replaceAll("\\p{M}", "").replace('ł', 'l')
                .replace('Ł', 'L').toLowerCase(Locale.ROOT).strip();
    }

    /** Mapa pól w kolejności, bez pustych wartości (Map.of nie przyjmuje null). */
    private static Map<String, Object> fields(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            if (keyValues[i + 1] != null) {
                map.put((String) keyValues[i], keyValues[i + 1]);
            }
        }
        return map;
    }

    private static Map<String, Object> object(Map<String, Object> properties, String... required) {
        return Map.of("type", "object", "properties", properties, "required", List.of(required));
    }

    private static Map<String, Object> string(String description) {
        return Map.of("type", "string", "description", description);
    }

    private static Map<String, Object> bool(String description) {
        return Map.of("type", "boolean", "description", description);
    }

    private static Map<String, Object> enumOf(String description, String... values) {
        return Map.of("type", "string", "description", description, "enum", List.of(values));
    }
}
