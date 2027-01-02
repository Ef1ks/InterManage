package com.intermanage.backend.assistant.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.assistant.dto.AssistantQuickCommand;
import com.intermanage.backend.assistant.dto.AssistantQuickReply;
import com.intermanage.backend.assistant.dto.AssistantQuickReply.Option;
import com.intermanage.backend.assistant.dto.AssistantQuickReply.Question;
import com.intermanage.backend.assistant.dto.AssistantQuickRequest;
import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.product.service.ProductCodeLinkService;
import com.intermanage.backend.promotion.service.PromotionRequestService;
import com.intermanage.backend.sales.service.SalesReportService;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Szybkie polecenia asystenta: klik, kod, wynik. Każde to stałe wywołanie narzędzi z {@link AssistantTools}, więc
 * uprawnienia, propozycje i ich zatwierdzanie są te same co przy odpowiedzi modelu, a model nie jest pytany. Czego
 * program nie wie (opakowanie kodu, stawka VAT, towar na wagę), o to pyta, zamiast zgadywać.
 */
@Component
public class AssistantQuickCommands {

    /** Okres sprzedaży liczony do ostatniego wgranego dnia. */
    static final int SALES_DAYS = 30;
    /** Dostawy z tylu dni; gdy żadnej nie było, z całego roku. */
    static final int PURCHASE_DAYS = 90;
    private static final int PURCHASE_DAYS_MAX = 365;
    /** Najwięcej podobnych artykułów do wyboru przy nieznanym kodzie. */
    private static final int SIMILAR_LIMIT = 4;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d.MM.yyyy");
    /** Stawki VAT z kasy; 0 w odpowiedzi znaczy „nie wiem”. */
    private static final List<Integer> VAT_PERCENTS = List.of(5, 8, 23);

    /** Zapis w rozmowie: tytuł nowej rozmowy, polecenie i odpowiedź; albo samo pytanie. */
    public record Outcome(String title, String asked, String answer, Question question) {

        private static Outcome ask(String text, List<Option> options) {
            return new Outcome(null, null, null, new Question(text, options));
        }
    }

    private final AssistantTools tools;
    private final ProductCodeLinkService codeLinks;
    private final PromotionRequestService promotions;
    private final SalesReportService salesReports;
    private final JsonMapper json;

    public AssistantQuickCommands(AssistantTools tools, ProductCodeLinkService codeLinks,
            PromotionRequestService promotions, SalesReportService salesReports, JsonMapper json) {
        this.tools = tools;
        this.codeLinks = codeLinks;
        this.promotions = promotions;
        this.salesReports = salesReports;
        this.json = json;
    }

    /** Polecenia, które osoba może doprowadzić do końca: bez prawa zatwierdzenia propozycji polecenia nie ma. */
    public List<AssistantQuickCommand> available(UUID storeId, AppUserPrincipal principal) {
        List<AssistantQuickCommand> result = new ArrayList<>();
        if (principal.isOwner() || Access.ARTICLE_STATS_CATEGORIES.stream().anyMatch(principal::has)) {
            result.addAll(List.of(AssistantQuickCommand.ARTICLE, AssistantQuickCommand.SALES,
                    AssistantQuickCommand.PURCHASES));
        }
        if (principal.isOwner() || principal.has("ARTICLE_CHANGES:VIEW")) {
            result.addAll(List.of(AssistantQuickCommand.LINK, AssistantQuickCommand.DELETE_CODE,
                    AssistantQuickCommand.PROMO_CODES,
                    AssistantQuickCommand.PLU));
            if (promotions.allowed(storeId, principal.getId())) {
                result.addAll(List.of(AssistantQuickCommand.PRICE, AssistantQuickCommand.PROMOTION));
            }
            result.addAll(List.of(AssistantQuickCommand.SALE_FIX, AssistantQuickCommand.BLOCK));
        }
        return result;
    }

    public Outcome run(UUID storeId, AppUserPrincipal principal, AssistantQuickRequest request,
            AssistantTools.Context context) {
        if (!available(storeId, principal).contains(request.command())) {
            throw ApiException.forbidden("Nie masz uprawnień do tego polecenia w tym sklepie");
        }
        if (request.command() == AssistantQuickCommand.LINK) {
            return link(storeId, principal, request, context);
        }
        if (request.command() == AssistantQuickCommand.DELETE_CODE) {
            return deleteCode(storeId, request, context);
        }
        ProductCodeLinkService.Target article = codeLinks.scanned(storeId, request.code());
        if (article.isNew() && (request.command() == AssistantQuickCommand.SALES
                || request.command() == AssistantQuickCommand.PURCHASES)) {
            throw ApiException.conflict("Artykuł " + name(article) + " założono po ostatnim raporcie kartoteki, więc "
                    + "jego sprzedaży i dostaw nie ma jeszcze w danych");
        }
        return switch (request.command()) {
            case ARTICLE -> article(article, context);
            case SALES -> sales(storeId, article, context);
            case PURCHASES -> purchases(article, context);
            case PROMO_CODES -> promoCodes(request, article, context);
            case PLU -> plu(request, article, context);
            case PRICE -> price(request, article, context);
            case PROMOTION -> promotion(request, article, context);
            case SALE_FIX -> saleFix(request, article, context);
            case BLOCK -> block(article, context);
            case LINK, DELETE_CODE -> throw new IllegalStateException();
        };
    }

    // --- sprawdzenia ---

    private Outcome article(ProductCodeLinkService.Target article, AssistantTools.Context context) {
        JsonNode card = call("article_details", Map.of("itm8", article.itm8()), context);
        List<String> facts = new ArrayList<>();
        BigDecimal price = number(card, "salePriceGross");
        BigDecimal promo = number(card, "promoPrice");
        if (promo != null) {
            facts.add("cena w promocji **" + money(promo) + "**" + (price == null ? "" : " (zwykła " + money(price) + ")")
                    + (card.hasNonNull("promoTo") ? " do " + day(card, "promoTo") : ""));
        } else if (price != null) {
            facts.add("cena **" + money(price) + "**");
        }
        if (number(card, "stock") != null) {
            facts.add("stan " + quantity(number(card, "stock")));
        }
        if (number(card, "marginPercent") != null) {
            facts.add("marża " + percent(number(card, "marginPercent")));
        }
        if (card.hasNonNull("pluCode")) {
            facts.add("PLU " + card.path("pluCode").asString());
        }
        String answer = name(article) + (facts.isEmpty() ? "" : ": " + String.join(", ", facts)) + "."
                + (card.path("active").asBoolean(true) ? "" : " Artykuł jest nieaktywny.");
        return done("Sprawdź artykuł", article, answer);
    }

    private Outcome sales(UUID storeId, ProductCodeLinkService.Target article, AssistantTools.Context context) {
        LocalDate last = salesReports.overview(storeId).lastSaleDate();
        if (last == null) {
            throw ApiException.conflict("W programie nie ma jeszcze sprzedaży tego sklepu");
        }
        LocalDate from = last.minusDays(SALES_DAYS - 1L);
        JsonNode sales = call("article_sales", Map.of("itm8", article.itm8(), "from", from.toString(), "to",
                last.toString(), "group_by", "week", "show_table", true), context);
        String period = "Od " + DAY.format(from) + " do " + DAY.format(last);
        BigDecimal sold = number(sales, "quantity");
        String answer;
        if (sold == null || sold.signum() == 0) {
            answer = period + " artykuł " + name(article) + " nie sprzedał się ani razu.";
        } else {
            BigDecimal margin = number(sales, "marginPercent");
            BigDecimal losses = number(sales, "lossesPurchaseValue");
            answer = period + " sprzedano **" + quantity(sold) + "** (" + name(article) + ") za "
                    + money(number(sales, "saleGross")) + " brutto. Średnio " + quantity(sold.divide(
                            BigDecimal.valueOf(SALES_DAYS), 1, RoundingMode.HALF_UP)) + " dziennie, marża "
                    + money(number(sales, "marginValue")) + (margin == null ? "" : " (" + percent(margin) + ")") + "."
                    + (losses == null || losses.signum() == 0 ? "" : " Straty: " + money(losses) + ".");
        }
        return done("Sprzedaż z " + SALES_DAYS + " dni", article, answer);
    }

    private Outcome purchases(ProductCodeLinkService.Target article, AssistantTools.Context context) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        JsonNode purchases = null;
        LocalDate from = today;
        for (int days : List.of(PURCHASE_DAYS, PURCHASE_DAYS_MAX)) {
            from = today.minusDays(days - 1L);
            purchases = call("article_purchases", Map.of("itm8", article.itm8(), "from", from.toString(), "to",
                    today.toString(), "show_table", true), context);
            if (purchases.path("deliveries").asInt() > 0) {
                break;
            }
        }
        int count = purchases.path("deliveries").asInt();
        if (count == 0) {
            return done("Ostatnie dostawy", article, "Od " + DAY.format(from) + " nie było żadnej dostawy artykułu "
                    + name(article) + ".");
        }
        JsonNode last = purchases.path("list").path(0);
        String answer = "Ostatnia dostawa " + name(article) + ": **" + day(last, "date") + "**"
                + (last.hasNonNull("supplier") ? ", " + last.path("supplier").asString() : "") + ", ilość "
                + quantity(number(last, "quantity"))
                + (number(last, "purchasePriceNet") == null ? "" : " po " + money(number(last, "purchasePriceNet")) + " netto")
                + "." + (count == 1 ? "" : " Dostaw od " + DAY.format(from) + ": " + count + ", razem "
                        + quantity(number(purchases, "quantity")) + (number(purchases, "averagePurchasePriceNet") == null
                                ? "" : ", średnio po " + money(number(purchases, "averagePurchasePriceNet")) + " netto") + ".");
        return done("Ostatnie dostawy", article, answer);
    }

    // --- kody ---

    /**
     * Kod z opakowania: gdy ma już artykuł albo czeka, mówimy to; inaczej propozycja dopięcia do artykułu wskazanego
     * przez osobę ({@code target}) albo potwierdzonego danymi sieci. Same podobne kody to pytanie, a nie propozycja.
     */
    private Outcome link(UUID storeId, AppUserPrincipal principal, AssistantQuickRequest request,
            AssistantTools.Context context) {
        String code = request.code().replaceAll("\\s", "");
        JsonNode check = call("check_code", Map.of("ean", code), context);
        String ean = check.path("ean").asString(code);
        String title = "Kod się nie czyta";
        if (check.path("storeCode").asBoolean(false)) {
            throw ApiException.conflict("Kod " + ean + " nadaje sklep (waga albo kod wewnętrzny), więc nie dopina się go "
                    + "do artykułu. Gdy waga nie przechodzi na kasę, użyj „Nie przechodzi przez kasę”");
        }
        boolean targeted = request.target() != null && !request.target().isBlank();
        JsonNode owner = check.path("assignedTo").path(0);
        if (!targeted && owner.hasNonNull("itm8")) {
            if (available(storeId, principal).contains(AssistantQuickCommand.ARTICLE)) {
                call("article_details", Map.of("itm8", owner.path("itm8").asString()), context);
            }
            return done(title, ean, "Kod " + ean + " jest już przy artykule **" + owner.path("name").asString()
                    + "**. Jeśli kasa go nie czyta, przyczyna jest inna: blokada sprzedaży, złe Przejście na kasy albo "
                    + "kasa bez świeżych danych. Sprawdzi to „Nie przechodzi przez kasę”.");
        }
        if (check.hasNonNull("waitingLink")) {
            return done(title, ean, "Kod " + ean + " czeka już na dopięcie do artykułu **"
                    + check.path("waitingLink").path("name").asString() + "**.");
        }
        if (targeted) {
            return linkTo(storeId, request, ean, codeLinks.scanned(storeId, request.target()), context);
        }
        Set<String> confirmed = new LinkedHashSet<>();
        check.path("matchingArticles").forEach(match -> confirmed.add(match.path("itm8").asString()));
        check.path("otherStores").forEach(store -> store.path("items").forEach(item -> {
            if (item.path("ourArticle").hasNonNull("itm8")) {
                confirmed.add(item.path("ourArticle").path("itm8").asString());
            }
        }));
        if (confirmed.size() == 1) {
            return linkTo(storeId, request, ean, codeLinks.scanned(storeId, confirmed.iterator().next()), context);
        }
        Map<String, String> similar = new LinkedHashMap<>();
        for (String field : List.of("matchingArticles", "sameProductCodes", "similarCodes")) {
            check.path(field).forEach(item -> similar.putIfAbsent(item.path("itm8").asString(), label(item)));
        }
        List<Option> options = similar.entrySet().stream().limit(SIMILAR_LIMIT)
                .map(item -> new Option(item.getValue(), Map.<String, Object>of("target", item.getKey()))).toList();
        return Outcome.ask(options.isEmpty()
                ? "Nie wiadomo, do którego artykułu należy kod " + ean + ". Zeskanuj artykuł, do którego go dopiąć"
                : "Podobne kody mają te artykuły. Do którego dopiąć kod " + ean + "?", options);
    }

    private Outcome linkTo(UUID storeId, AssistantQuickRequest request, String ean,
            ProductCodeLinkService.Target target, AssistantTools.Context context) {
        ProductCodeLinkService.CodeOwner owner = codeLinks.otherOwner(storeId, target.itm8(), ean);
        boolean move = Boolean.TRUE.equals(request.move());
        if (owner != null && !move) {
            return Outcome.ask("Kod " + ean + " ma teraz artykuł " + owner.name() + ". Przenieść go do "
                    + name(target) + "?", List.of(new Option("Tak, przenieś kod", Map.of("move", true, "target",
                            target.itm8()))));
        }
        Map<String, Object> args = new LinkedHashMap<>(Map.of("itm8", target.itm8(), "ean", ean, "move", move));
        if (request.pack() != null) {
            args.put("pack", request.pack());
        }
        Map<String, Object> raw = tools.run("propose_code_link", json.valueToTree(args), context);
        if (raw.get("error") instanceof String error && error.startsWith("Odmowa")) {
            throw ApiException.forbidden("Dane nie potwierdzają, że kod " + ean + " należy do artykułu " + name(target)
                    + ". Takie dopięcie może zlecić kierownik");
        }
        JsonNode result = result(raw);
        if (result.has("packChoice")) {
            return packQuestion(result, Map.of("target", target.itm8()));
        }
        return done("Kod się nie czyta", ean, "Kod " + ean + " pasuje do artykułu **" + name(target)
                + "**. Zatwierdź dopięcie, resztę zrobi komputer sklepu.");
    }

    /** Kod znika z artykułu; gdy ma go kilka artykułów, najpierw wybór, z którego. */
    private Outcome deleteCode(UUID storeId, AssistantQuickRequest request, AssistantTools.Context context) {
        String code = request.code().replaceAll("\\s", "");
        String target = request.target() == null || request.target().isBlank() ? null : request.target();
        if (target == null && code.matches("\\d{4,14}")) {
            List<ProductCodeLinkService.CodeOwner> owners = codeLinks.owners(storeId, code);
            if (owners.size() > 1) {
                return Outcome.ask("Kod " + code + " ma kilka artykułów. Z którego go usunąć?", owners.stream()
                        .limit(SIMILAR_LIMIT).map(owner -> new Option(owner.name(),
                                Map.<String, Object>of("target", owner.itm8()))).toList());
            }
        }
        Map<String, Object> args = new LinkedHashMap<>(Map.of("ean", code));
        if (target != null) {
            args.put("article", target);
        }
        JsonNode item = item(call("propose_code_delete", Map.of("items", List.of(args)), context));
        String ean = item.path("ean").asString(code);
        String name = item.path("name").asString();
        String answer;
        if (item.path("onlyCode").asBoolean(false)) {
            answer = "Kod " + ean + " to jedyny kod artykułu **" + name + "**, więc można usunąć tylko cały artykuł. "
                    + (item.hasNonNull("stock") ? "Stan wynosi 0." : "Stanu jeszcze nie znamy: sprawdź go w Mercalys.");
        } else if (item.hasNonNull("newPriority")) {
            answer = "Kod " + ean + " jest priorytetowy w artykule **" + name + "**. Priorytet przejdzie na "
                    + item.path("newPriority").asString() + ", a potem kod zostanie usunięty.";
        } else {
            answer = "Kod " + ean + " zniknie z artykułu **" + name + "**. Kod priorytetowy się nie zmieni.";
        }
        return done("Usuń kod EAN", ean, answer);
    }

    private Outcome promoCodes(AssistantQuickRequest request, ProductCodeLinkService.Target article,
            AssistantTools.Context context) {
        Map<String, Object> args = new LinkedHashMap<>(Map.of("code", article.itm8()));
        if (request.pack() != null) {
            args.put("pack", request.pack());
        }
        JsonNode result = call("propose_promo_codes", args, context);
        if (result.has("packChoice")) {
            return packQuestion(result, Map.of());
        }
        Map<String, List<String>> byState = new LinkedHashMap<>();
        result.path("codes").forEach(code -> byState
                .computeIfAbsent(code.path("state").asString(), key -> new ArrayList<>())
                .add(code.path("discountPercent").asInt() + "%"));
        List<String> parts = new ArrayList<>();
        if (byState.containsKey("NEW")) {
            parts.add("Do dodania: **" + String.join(", ", byState.get("NEW")) + "**.");
        }
        if (byState.containsKey("PRESENT")) {
            parts.add((byState.size() == 1 ? "Artykuł ma już wszystkie kody: " : "Artykuł ma już: ")
                    + String.join(", ", byState.get("PRESENT")) + ".");
        }
        if (byState.containsKey("WAITING")) {
            parts.add("Czekają na dopięcie: " + String.join(", ", byState.get("WAITING")) + ".");
        }
        if (byState.containsKey("OTHER_ARTICLE")) {
            parts.add("Kod ma inny artykuł: " + String.join(", ", byState.get("OTHER_ARTICLE")) + ".");
        }
        return done("Kody przeceny", article, name(article) + ". " + String.join(" ", parts));
    }

    private Outcome plu(AssistantQuickRequest request, ProductCodeLinkService.Target article,
            AssistantTools.Context context) {
        JsonNode result = call("propose_plu_code", Map.of("itm8", article.itm8(), "weighed_confirmed",
                Boolean.TRUE.equals(request.weighed())), context);
        String title = "Kod PLU";
        if (result.path("shown").asBoolean(false)) {
            return done(title, article, "Kod PLU dla **" + name(article) + "**."
                    + (result.path("scaleCode").asString("").startsWith("24") ? ""
                            : " Artykuł nie ma kodu wagi, więc najpierw dostanie wolny."));
        }
        if (result.hasNonNull("pluCode")) {
            return done(title, article, name(article) + " ma już kod PLU **" + result.path("pluCode").asString()
                    + "**.");
        }
        if (result.hasNonNull("unit")) {
            return Outcome.ask(name(article) + " jest teraz na " + result.path("unit").asString()
                    + ". Kod PLU przestawi go na wagę (kg). Zmienić?",
                    List.of(new Option("Tak, na wagę", Map.of("weighed", true))));
        }
        return done(title, article, name(article) + ": " + result.path("info").asString("kod PLU jest już zakładany."));
    }

    // --- cena i kasa ---

    private Outcome price(AssistantQuickRequest request, ProductCodeLinkService.Target article,
            AssistantTools.Context context) {
        JsonNode item = item(call("propose_price_changes", Map.of("items", List.of(Map.of("code", article.itm8(),
                "price", required(request.price(), "Podaj nową cenę")))), context));
        BigDecimal regular = number(item, "regularPrice");
        return done("Zmiana ceny", article, "**" + name(article) + "**: "
                + (regular == null ? "nowa cena " : money(regular) + " → ") + money(number(item, "price")) + "."
                + margin(item));
    }

    private Outcome promotion(AssistantQuickRequest request, ProductCodeLinkService.Target article,
            AssistantTools.Context context) {
        if (request.to() == null) {
            throw ApiException.badRequest("Podaj ostatni dzień promocji");
        }
        JsonNode item = item(call("propose_promotions", Map.of("items", List.of(Map.of("code", article.itm8(),
                "price", required(request.price(), "Podaj cenę promocji"), "to", request.to().toString()))), context));
        BigDecimal regular = number(item, "regularPrice");
        return done("Promocja", article, "**" + name(article) + "**: promocja " + money(number(item, "price"))
                + (regular == null ? "" : " zamiast " + money(regular)) + ", od dziś do " + DAY.format(request.to())
                + "." + margin(item));
    }

    private static String margin(JsonNode item) {
        BigDecimal margin = number(item, "marginPercent");
        BigDecimal wanted = number(item, "requiredMarginPercent");
        String text = margin == null ? " Marży nie da się policzyć: brakuje ceny zakupu albo stawki VAT."
                : " Marża od ostatniego zakupu: " + percent(margin)
                        + (wanted == null ? "." : ", wymagana " + percent(wanted) + ".");
        return "NOT_CHEAPER".equals(item.path("warning").asString("")) ? text + " Cena nie jest niższa od zwykłej."
                : text;
    }

    private Outcome saleFix(AssistantQuickRequest request, ProductCodeLinkService.Target article,
            AssistantTools.Context context) {
        Map<String, Object> args = new LinkedHashMap<>(Map.of("code", article.itm8()));
        if (request.weighed() != null) {
            args.put("sold_by", request.weighed() ? "weight" : "piece");
        }
        if (request.vatPercent() != null && VAT_PERCENTS.contains(request.vatPercent())) {
            args.put("vat_percent", request.vatPercent());
        }
        args.put("unblock", Boolean.TRUE.equals(request.unblock()));
        JsonNode item = item(call("propose_sale_fix", Map.of("items", List.of(args)), context));
        if (item.hasNonNull("blocked")) {
            return Outcome.ask(name(article) + " jest zablokowany na kasach i ostatnio się nie sprzedawał. "
                    + "Odblokować sprzedaż?", List.of(new Option("Tak, odblokuj", Map.of("unblock", true))));
        }
        if (item.path("vatUnknown").asBoolean(false) && request.vatPercent() == null) {
            List<Option> options = new ArrayList<>(VAT_PERCENTS.stream()
                    .map(percent -> new Option(percent + "%", Map.<String, Object>of("vatPercent", percent))).toList());
            options.add(new Option("Nie wiem", Map.of("vatPercent", 0)));
            return Outcome.ask("Nie wiadomo, jaką stawkę VAT ma " + name(article) + ". Wybierz stawkę", options);
        }
        boolean weighed = item.path("soldBy").asString("").equals("weight");
        StringBuilder answer = new StringBuilder("**" + name(article) + "** ma się sprzedawać "
                + (weighed ? "na wagę" : "na sztuki")
                + ". Komputer sklepu sprawdzi kartę w Mercalys, poprawi to, co jest źle, i wyśle zmiany na kasy.");
        if (item.hasNonNull("doubt")) {
            answer.append(' ').append(sentence(item.path("doubt").asString()));
        }
        if (item.path("noPluCode").asBoolean(false)) {
            JsonNode plu = call("propose_plu_code", Map.of("itm8", article.itm8(), "weighed_confirmed", true), context);
            answer.append(plu.path("shown").asBoolean(false)
                    ? " Brakuje mu kodu PLU, bez którego waga nie przejdzie na kasę: zatwierdź też jego założenie."
                    : " Kod PLU jest właśnie zakładany.");
        }
        return done("Nie przechodzi przez kasę", article, answer.toString());
    }

    private Outcome block(ProductCodeLinkService.Target article, AssistantTools.Context context) {
        JsonNode item = item(call("propose_sale_fix", Map.of("items", List.of(Map.of("code", article.itm8(), "block",
                true))), context));
        return done("Zablokuj sprzedaż", article, "**" + name(article) + "** nie będzie się sprzedawał na kasach."
                + (item.hasNonNull("doubt") ? " " + sentence(item.path("doubt").asString()) : ""));
    }

    // --- pomocnicze ---

    private JsonNode call(String tool, Map<String, Object> args, AssistantTools.Context context) {
        return result(tools.run(tool, json.valueToTree(args), context));
    }

    private JsonNode result(Map<String, Object> raw) {
        if (raw.get("error") instanceof String error) {
            throw ApiException.conflict(error);
        }
        return json.valueToTree(raw.get("result"));
    }

    /** Wynik jedynego artykułu z listy; jego błąd to odpowiedź dla osoby. */
    private static JsonNode item(JsonNode result) {
        JsonNode item = result.path("items").path(0);
        if (item.hasNonNull("error")) {
            throw ApiException.conflict(item.path("error").asString());
        }
        return item;
    }

    private static Outcome packQuestion(JsonNode result, Map<String, Object> answer) {
        List<Option> options = new ArrayList<>();
        result.path("packChoice").forEach(option -> {
            Map<String, Object> fields = new LinkedHashMap<>(answer);
            fields.put("pack", option.path("pack").decimalValue());
            options.add(new Option("Opakowanie " + quantity(option.path("pack").decimalValue())
                    + (option.hasNonNull("name") ? ": " + option.path("name").asString() : ""), fields));
        });
        return Outcome.ask("Kody artykułu " + result.path("name").asString() + " mają różne opakowania. Dla którego?",
                options);
    }

    private static Outcome done(String title, ProductCodeLinkService.Target article, String answer) {
        String code = article.product() == null || article.product().getEan() == null
                || article.product().getEan().isBlank() ? article.itm8() : article.product().getEan().strip();
        return new Outcome(title + ": " + name(article), title + ": " + name(article) + " (" + code + ")", answer, null);
    }

    private static Outcome done(String title, String code, String answer) {
        return new Outcome(title + ": " + code, title + ": " + code, answer, null);
    }

    private static <T> T required(T value, String message) {
        if (value == null) {
            throw ApiException.badRequest(message);
        }
        return value;
    }

    private static String name(ProductCodeLinkService.Target article) {
        return label(article.name() == null ? article.itm8() : article.name(), article.brand());
    }

    private static String label(JsonNode item) {
        return label(item.path("name").asString(item.path("itm8").asString()), item.path("brand").asString(""));
    }

    private static String label(String name, String brand) {
        return brand == null || brand.isBlank() ? name.strip() : name.strip() + " - " + brand.strip();
    }

    private static String sentence(String text) {
        return text.endsWith(".") ? text : text + ".";
    }

    private static BigDecimal number(JsonNode node, String field) {
        return node.path(field).isNumber() ? node.path(field).decimalValue() : null;
    }

    private static String day(JsonNode node, String field) {
        return DAY.format(LocalDate.parse(node.path(field).asString().substring(0, 10)));
    }

    private static String money(BigDecimal value) {
        return value == null ? "?" : format("#,##0.00", value) + " zł";
    }

    private static String percent(BigDecimal value) {
        return format("#,##0.0#", value) + "%";
    }

    private static String quantity(BigDecimal value) {
        return format("#,##0.###", value);
    }

    /** Liczba po polsku z odstępem, który nie łamie wiersza. */
    private static String format(String pattern, BigDecimal value) {
        DecimalFormatSymbols symbols = DecimalFormatSymbols.getInstance(Locale.forLanguageTag("pl-PL"));
        symbols.setGroupingSeparator('\u00a0');
        DecimalFormat format = new DecimalFormat(pattern, symbols);
        format.setRoundingMode(RoundingMode.HALF_UP);
        return format.format(value);
    }
}
