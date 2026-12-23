package com.intermanage.backend.produceorder.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.NavigableMap;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.produceorder.component.DeliveryDays;
import com.intermanage.backend.leaflet.repository.PromoLeafletLineRepository;
import com.intermanage.backend.produceorder.component.OrderQuantity;
import com.intermanage.backend.produceorder.component.ProduceArticle;
import com.intermanage.backend.produceorder.component.ProduceDemand;
import com.intermanage.backend.produceorder.component.ProduceDemand.Basis;
import com.intermanage.backend.produceorder.component.ProduceDemand.Forecast;
import com.intermanage.backend.produceorder.component.ProduceDemand.Key;
import com.intermanage.backend.produceorder.component.ProduceDemand.StoreSales;
import com.intermanage.backend.produceorder.component.ProduceSeason;
import com.intermanage.backend.produceorder.component.PromoLift;
import com.intermanage.backend.produceorder.dto.ProduceLeaflets;
import com.intermanage.backend.produceorder.dto.ProduceOrderProposal;
import com.intermanage.backend.produceorder.dto.ProduceOrderProposal.Flag;
import com.intermanage.backend.produceorder.entity.ProduceKind;
import com.intermanage.backend.produceorder.entity.ProduceKindName;
import com.intermanage.backend.produceorder.entity.ProduceLeafletForm;
import com.intermanage.backend.produceorder.entity.ProduceLeafletLine;
import com.intermanage.backend.produceorder.entity.ProduceOrderSettings;
import com.intermanage.backend.produceorder.mapper.ProduceCalendarMapper;
import com.intermanage.backend.produceorder.mapper.ProduceLeafletMapper;
import com.intermanage.backend.produceorder.repository.ProduceKindNameRepository;
import com.intermanage.backend.produceorder.repository.ProduceKindRepository;
import com.intermanage.backend.produceorder.repository.ProduceLeafletLineRepository;
import com.intermanage.backend.produceorder.repository.ProduceOrderSettingsRepository;
import com.intermanage.backend.produceorder.repository.ProduceSalesRepository;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.staff.component.ScheduleCalendar;
import com.intermanage.backend.staff.entity.StaffOpenHoliday;
import com.intermanage.backend.staff.repository.StaffOpenHolidayRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Propozycja zamówienia warzyw i owoców: prognoza sprzedaży rodzaju ({@link ProduceDemand}) od dnia dostawy do dnia przed
 * następną dostawą, z poprawką na straty, a po włączeniu w ustawieniach sklepu także na stan ({@link OrderQuantity}).
 * Data zamówienia z przeszłości liczy tak, jakby nowszej sprzedaży nie było, i pokazuje obok prawdziwą sprzedaż.
 */
@Service
public class ProduceOrderService {

    private static final int MAX_DAYS = 14;
    private static final int MAX_PAST_DAYS = 180;
    /** Zapas dat wokół odpowiednika rok temu na wygładzanie sezonu. */
    private static final int HISTORY_MARGIN = 6;

    /** Popyt z kalendarza, od którego rodzaj, którego teraz nie mamy, w ogóle się proponuje. */
    private static final double IN_SEASON = 20;
    /** Popyt, od którego brak podstawowego rodzaju jest brakiem w ofercie. */
    private static final double EXPECTED_IN_RANGE = 40;
    private static final double SEASON_CHANGE = 20;
    private static final int SEASON_AHEAD_DAYS = 30;
    private static final int SILENT_DAYS = 3;
    /** Tyle jednostek musiało się nie sprzedać, żeby cisza była brakiem towaru, a nie przypadkiem. */
    private static final double SILENT_QUANTITY = 2;
    private static final double RARE_WEEKLY = 2;
    /**
     * Linia protokołu warta co najmniej tyle (zakup netto) i większa niż sprzedaż rodzaju z miesiąca to pomyłka przy
     * wpisywaniu (9405 włoszczyzn zamiast 9), cofana potem inną linią: bez tego jeden błąd zmieniałby zamówienia
     * przez dwa miesiące.
     */
    private static final double TYPO_VALUE = 1000;
    private static final double TYPO_DAYS = 28;

    private final ProduceKindRepository kinds;
    private final ProduceKindNameRepository names;
    private final ProduceOrderSettingsRepository settings;
    private final ProduceSalesRepository sales;
    private final SaleRepository reportSettings;
    private final StoreRepository stores;
    private final StaffOpenHolidayRepository openHolidays;
    private final AppUserRepository users;
    private final ProduceCalendarMapper mapper;
    private final ProduceLeafletLineRepository leafletLines;
    private final ProduceLeafletMapper leafletMapper;
    private final PromoLeafletLineRepository promoLines;

    public ProduceOrderService(ProduceKindRepository kinds, ProduceKindNameRepository names,
            ProduceOrderSettingsRepository settings, ProduceSalesRepository sales, SaleRepository reportSettings,
            StoreRepository stores, StaffOpenHolidayRepository openHolidays, AppUserRepository users,
            ProduceCalendarMapper mapper, ProduceLeafletLineRepository leafletLines,
            ProduceLeafletMapper leafletMapper, PromoLeafletLineRepository promoLines) {
        this.kinds = kinds;
        this.names = names;
        this.settings = settings;
        this.sales = sales;
        this.reportSettings = reportSettings;
        this.stores = stores;
        this.openHolidays = openHolidays;
        this.users = users;
        this.mapper = mapper;
        this.leafletLines = leafletLines;
        this.leafletMapper = leafletMapper;
        this.promoLines = promoLines;
    }

    /**
     * Artykuły sklepu z rodzajem (po ITM8), ich sprzedaż, dni promocji rodzajów z gazetek wgranych w sklepie i ceny
     * promocyjne artykułów z gazetek i listy promocji.
     */
    private record StoreData(Map<String, ProduceArticle> articles, Map<String, Key> keys, StoreSales sales,
            Map<String, Set<LocalDate>> leaflets, List<PromoLift.Offer> offers) {
    }

    /** Okres ostatniej sprzedaży (z dniami zamówienia, do sprawdzenia prognozy) i odpowiadający mu rok temu. */
    private record Range(LocalDate from, LocalDate to, LocalDate historyFrom, LocalDate historyTo) {
    }

    /** Straty artykułu w jednostce rodzaju i w zakupie netto. */
    private record Loss(double quantity, double value) {
        static final Loss NONE = new Loss(0, 0);
    }

    /** Dane wszystkich sklepów do liczenia zamówień do podanego dnia. */
    private record Loaded(StoreData own, List<StoreData> others, List<ProduceLeafletLine> announced, int newNames) {
    }

    /** Dostawa i pierwszy dzień, na który już nie musi starczyć. */
    private record Cover(LocalDate delivery, LocalDate end) {
    }

    @Transactional
    public void changeSettings(UUID storeId, boolean useStock, UUID userId) {
        ProduceOrderSettings row = settings.findById(storeId).orElseGet(() -> new ProduceOrderSettings(storeId));
        row.update(useStock, users.getReferenceById(userId));
        settings.save(row);
    }

    @Transactional(readOnly = true)
    public ProduceOrderProposal proposal(UUID storeId, LocalDate orderDate, LocalDate deliveryDate,
            LocalDate nextDeliveryDate) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        validate(orderDate, deliveryDate, nextDeliveryDate, today);
        List<LocalDate> coverDays = openDays(storeId, deliveryDate, nextDeliveryDate.minusDays(1));
        if (coverDays.isEmpty()) {
            throw ApiException.badRequest("Od dostawy do następnej dostawy sklep jest zamknięty.");
        }
        LocalDate lastSale = sales.findLastSaleDate(storeId).orElse(null);
        LocalDate asOf = lastSale == null || lastSale.isBefore(orderDate) ? lastSale : orderDate.minusDays(1);
        boolean useStock = settings.findById(storeId).map(ProduceOrderSettings::isUseStock).orElse(false);
        LocalDateTime stockDate = sales.findStockDate(storeId).orElse(null);
        boolean stockUsed = useStock && stockDate != null && !orderDate.isBefore(today);

        Map<String, ProduceKind> active = kinds.findActive().stream()
                .collect(Collectors.toMap(kind -> kind.getId().toString(), Function.identity()));
        if (active.isEmpty() || asOf == null) {
            return new ProduceOrderProposal(!active.isEmpty(), 0, orderDate, deliveryDate, nextDeliveryDate, asOf,
                    useStock, false, stockDate, coverDays, 0, BigDecimal.ZERO, null,
                    List.of(), List.of());
        }

        Loaded loaded = load(storeId, asOf, coverDays.getLast());
        Calculation calculation = new Calculation(storeId, loaded.own(), loaded.others(), active, asOf, deliveryDate,
                coverDays, stockUsed ? stockDate.toLocalDate() : null, lastSale, loaded.announced());
        List<ProduceOrderProposal.Item> items = calculation.items(kind -> true);
        Set<UUID> proposed = items.stream().map(ProduceOrderProposal.Item::kindId).collect(Collectors.toSet());
        List<ProduceOrderProposal.MissingKind> missing = active.values().stream()
                .filter(kind -> kind.isCore() && kind.isDescribed() && !proposed.contains(kind.getId()))
                .filter(kind -> ProduceSeason.demand(months(kind), deliveryDate) >= EXPECTED_IN_RANGE)
                .sorted(Comparator.comparing(ProduceKind::getCategory).thenComparing(ProduceKind::getName))
                .map(mapper::toMissing).toList();

        double loss = calculation.lossValue();
        double lossAndCost = loss + calculation.costValue();
        return new ProduceOrderProposal(true, loaded.newNames(), orderDate, deliveryDate, nextDeliveryDate, asOf,
                useStock, stockUsed, stockDate, coverDays, calculation.lossDays, scaled(loss, 2),
                lossAndCost > 0 ? percent(loss / lossAndCost) : null, items, missing);
    }

    /**
     * Ile zamówić każdego artykułu z formularzy IMC na każdą jego przyszłą dostawę. Dostawa musi starczyć do następnej
     * dostawy tego samego formularza, a ostatnia do końca gazetki albo tygodnia oferty, bo potem tego towaru tym
     * formularzem już się nie zamówi. Ilości są bez odejmowania stanu: do dostawy zostaje kilka innych zamówień.
     */
    @Transactional(readOnly = true)
    public ProduceLeaflets.Quantities leafletQuantities(UUID storeId) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        Map<String, ProduceKind> active = kinds.findActive().stream()
                .collect(Collectors.toMap(kind -> kind.getId().toString(), Function.identity()));
        // Gazetka pierwsza: artykuł, który jest i w niej, i w ofercie, ma ilość tylko w gazetce.
        List<ProduceLeafletLine> wanted = leafletLines.findSince(today).stream()
                .filter(line -> line.getKind() != null && active.containsKey(line.getKind().getId().toString()))
                .sorted(Comparator.comparing((ProduceLeafletLine line) -> !line.getForm().isPromotional())
                        .thenComparing(line -> line.getForm().getValidFrom())
                        .thenComparing(line -> line.getForm().getPortalNumber()))
                .toList();
        Map<Cover, List<ProduceLeafletLine>> byCover = new LinkedHashMap<>();
        for (ProduceLeafletLine line : wanted) {
            covers(line.getForm(), today).forEach(cover -> byCover.computeIfAbsent(cover, any -> new ArrayList<>())
                    .add(line));
        }
        LocalDate lastSale = sales.findLastSaleDate(storeId).orElse(null);
        if (byCover.isEmpty() || lastSale == null) {
            return new ProduceLeaflets.Quantities(List.of());
        }
        LocalDate asOf = lastSale.isBefore(today) ? lastSale : today.minusDays(1);
        LocalDate lastDay = byCover.keySet().stream().map(Cover::end).max(Comparator.naturalOrder()).orElseThrow()
                .minusDays(1);
        Loaded loaded = load(storeId, asOf, lastDay);
        Map<UUID, List<ProduceLeaflets.Quantity>> result = new LinkedHashMap<>();
        Map<String, Integer> counted = new HashMap<>();
        byCover.forEach((cover, lines) -> {
            List<LocalDate> coverDays = openDays(storeId, cover.delivery(), cover.end().minusDays(1));
            if (coverDays.isEmpty()) {
                return;
            }
            Set<UUID> kindIds = lines.stream().map(line -> line.getKind().getId()).collect(Collectors.toSet());
            Map<UUID, List<ProduceOrderProposal.Item>> items = new Calculation(storeId, loaded.own(), loaded.others(),
                    active, asOf, cover.delivery(), coverDays, null, lastSale, loaded.announced())
                    .items(kind -> kindIds.contains(kind.getId())).stream()
                    .collect(Collectors.groupingBy(ProduceOrderProposal.Item::kindId));
            for (ProduceLeafletLine line : lines) {
                ProduceLeaflets.Quantity quantity = quantity(line, items.getOrDefault(line.getKind().getId(),
                        List.of()), cover, coverDays.getLast(), counted);
                if (quantity != null) {
                    result.computeIfAbsent(line.getId(), any -> new ArrayList<>()).add(quantity);
                }
            }
        });
        result.values().forEach(list -> list.sort(Comparator.comparing(ProduceLeaflets.Quantity::day)));
        return new ProduceLeaflets.Quantities(result.entrySet().stream()
                .map(entry -> new ProduceLeaflets.LineQuantities(entry.getKey(), entry.getValue())).toList());
    }

    private static List<Cover> covers(ProduceLeafletForm form, LocalDate today) {
        List<LocalDate> deliveries = form.getDeliveries();
        List<Cover> covers = new ArrayList<>();
        for (int i = 0; i < deliveries.size(); i++) {
            LocalDate delivery = deliveries.get(i);
            if (!delivery.isAfter(today)) {
                continue;
            }
            LocalDate end = i + 1 < deliveries.size() ? deliveries.get(i + 1)
                    : form.getValidTo().isBefore(delivery) ? DeliveryDays.nextAfter(delivery)
                    : form.getValidTo().plusDays(1);
            covers.add(new Cover(delivery, min(end, delivery.plusDays(MAX_DAYS))));
        }
        return covers;
    }

    /** {@code counted}: artykuł i dostawa, które ma już inny formularz (gazetka ma np. osobny formularz pierwszej strony). */
    private static ProduceLeaflets.Quantity quantity(ProduceLeafletLine line, List<ProduceOrderProposal.Item> items,
            Cover cover, LocalDate lastDay, Map<String, Integer> counted) {
        List<ProduceOrderProposal.Article> matched = items.stream().flatMap(item -> item.articles().stream())
                .filter(article -> article.quantity() != null && article.share().signum() > 0)
                .filter(article -> line.getNameKeys().contains(ProduceCalendarService.key(article.name())))
                .sorted(Comparator.comparing(ProduceOrderProposal.Article::share).reversed()).toList();
        int number = line.getForm().getPortalNumber();
        if (!matched.isEmpty()) {
            boolean weighed = matched.getFirst().weighed();
            List<ProduceOrderProposal.Article> same = matched.stream().filter(article -> article.weighed() == weighed)
                    .toList();
            BigDecimal quantity = null;
            Integer otherForm = null;
            for (ProduceOrderProposal.Article article : same) {
                Integer first = counted.putIfAbsent(cover.delivery() + ":" + article.itm8(), number);
                if (first == null || first == number) {
                    quantity = quantity == null ? article.quantity() : quantity.add(article.quantity());
                } else {
                    otherForm = first;
                }
            }
            return new ProduceLeaflets.Quantity(cover.delivery(), lastDay, quantity, weighed, false,
                    quantity == null ? otherForm : null);
        }
        // Stała oferta to zwykle towar, którego sklep po prostu nie prowadzi; nowy towar z gazetki trzeba mieć.
        if (!line.getForm().isPromotional() || items.isEmpty()) {
            return null;
        }
        ProduceOrderProposal.Item item = items.stream()
                .max(Comparator.comparing(ProduceOrderProposal.Item::kilograms)).orElseThrow();
        long sold = item.articles().stream().filter(article -> article.share().signum() > 0).count();
        double quantity = item.quantity().doubleValue() / (sold + 1);
        BigDecimal pack = item.kilograms() ? ProduceArticle.packKilograms(line.getName()) : null;
        boolean kilograms = item.kilograms() && pack == null;
        return new ProduceLeaflets.Quantity(cover.delivery(), lastDay,
                OrderQuantity.round(pack == null ? quantity : quantity / pack.doubleValue(), kilograms), kilograms, true,
                null);
    }

    /** Sprzedaż i promocje wszystkich sklepów; promocje z gazetek i formularzy działają w każdym. */
    private Loaded load(UUID storeId, LocalDate asOf, LocalDate lastDay) {
        reportSettings.tuneForReport();
        Map<String, String> kindOfName = new HashMap<>();
        Set<String> knownNames = new HashSet<>();
        for (ProduceKindName name : names.findAllWithKind()) {
            knownNames.add(name.getNameKey());
            if (name.getKind() != null && name.getKind().getDeletedAt() == null) {
                kindOfName.put(name.getNameKey(), name.getKind().getId().toString());
            }
        }
        Range range = range(asOf, lastDay);
        Set<String> newNames = new HashSet<>();
        StoreData own = load(storeId, range, asOf, kindOfName, name -> {
            if (!knownNames.contains(name)) {
                newNames.add(name);
            }
        });
        List<StoreData> others = stores.findActiveOrdered().stream().map(Store::getId)
                .filter(id -> !id.equals(storeId))
                .map(id -> load(id, range, asOf, kindOfName, name -> { })).toList();
        List<StoreData> all = Stream.concat(Stream.of(own), others.stream()).toList();
        shareLeaflets(all);
        List<ProduceLeafletLine> announced = leafletLines.findPromoted(range.from(), range.to());
        announce(all, announced, range);

        return new Loaded(own, others, announced, newNames.size());
    }

    private static void validate(LocalDate orderDate, LocalDate deliveryDate, LocalDate nextDeliveryDate,
            LocalDate today) {
        if (deliveryDate.isBefore(orderDate)) {
            throw ApiException.badRequest("Dostawa nie może być przed zamówieniem.");
        }
        if (!nextDeliveryDate.isAfter(deliveryDate)) {
            throw ApiException.badRequest("Następna dostawa musi być po tej dostawie.");
        }
        if (ChronoUnit.DAYS.between(orderDate, deliveryDate) > MAX_DAYS
                || ChronoUnit.DAYS.between(deliveryDate, nextDeliveryDate) > MAX_DAYS) {
            throw ApiException.badRequest("Między datami może być najwyżej " + MAX_DAYS + " dni.");
        }
        if (orderDate.isBefore(today.minusDays(MAX_PAST_DAYS)) || orderDate.isAfter(today.plusDays(MAX_DAYS))) {
            throw ApiException.badRequest("Data zamówienia może być od " + MAX_PAST_DAYS + " dni wstecz do " + MAX_DAYS
                    + " dni naprzód.");
        }
    }

    /** Dni otwarcia: bez świąt, chyba że sklep zaznaczył w grafiku, że wtedy pracuje. */
    private List<LocalDate> openDays(UUID storeId, LocalDate from, LocalDate to) {
        if (from.isAfter(to)) {
            return List.of();
        }
        Set<LocalDate> open = openHolidays.findActive(List.of(storeId), from, to).stream()
                .map(StaffOpenHoliday::getDay).collect(Collectors.toSet());
        return from.datesUntil(to.plusDays(1)).filter(day -> !ScheduleCalendar.isClosed(day) || open.contains(day))
                .toList();
    }

    private static Range range(LocalDate asOf, LocalDate lastDay) {
        LocalDate from = asOf.minusDays(ProduceDemand.RECENT_DAYS - 1L);
        LocalDate to = max(lastDay, asOf);
        List<LocalDate> yearAgo = from.datesUntil(to.plusDays(1)).map(ProduceSeason::yearAgo).sorted().toList();
        return new Range(from, to, yearAgo.getFirst().minusDays(HISTORY_MARGIN),
                yearAgo.getLast().plusDays(HISTORY_MARGIN));
    }

    /** {@code names} dostaje klucz nazwy każdego artykułu stoiska, także bez rodzaju. */
    private StoreData load(UUID storeId, Range range, LocalDate asOf, Map<String, String> kindOfName,
            Consumer<String> names) {
        Map<String, ProduceArticle> articles = new HashMap<>();
        Map<String, Key> keys = new HashMap<>();
        for (ProduceSalesRepository.Article row : sales.findArticles(storeId, range.historyFrom())) {
            String name = ProduceCalendarService.key(row.getName());
            names.accept(name);
            String kind = kindOfName.get(name);
            if (kind != null) {
                ProduceArticle article = ProduceArticle.of(row);
                articles.put(article.itm8(), article);
                keys.put(article.itm8(), new Key(kind, article.kilograms()));
            }
        }
        NavigableMap<LocalDate, Double> department = new TreeMap<>();
        Map<Key, NavigableMap<LocalDate, Double>> byKind = new HashMap<>();
        Map<String, Set<LocalDate>> promotions = new HashMap<>();
        Map<String, Set<LocalDate>> leaflets = new HashMap<>();
        Map<Key, NavigableMap<LocalDate, Double>> prices = new HashMap<>();
        List<PromoLift.Offer> offers = new ArrayList<>();
        if (!articles.isEmpty()) {
            List<ProduceArticle> list = List.copyOf(articles.values());
            String[] itm8s = itm8s(list);
            for (ProduceSalesRepository.DaySales day : sales.findDaySales(storeId, itm8s,
                    list.stream().map(article -> keys.get(article.itm8()).kindId()).toArray(String[]::new),
                    list.stream().map(ProduceArticle::kilograms).toArray(Boolean[]::new), factors(list),
                    range.from(), range.to(), range.historyFrom(), range.historyTo())) {
                department.merge(day.getSaleDate(), day.getGross().doubleValue(), Double::sum);
                if (day.getQuantity().signum() > 0) {
                    Key key = new Key(day.getKind(), day.getKilograms());
                    byKind.computeIfAbsent(key, any -> new TreeMap<>())
                            .put(day.getSaleDate(), day.getQuantity().doubleValue());
                    // Cena tylko do dnia zamówienia: promocję poznajemy po cenie z kasy, której z przyszłości nie ma.
                    if (day.getGross().signum() > 0 && !day.getSaleDate().isAfter(asOf)) {
                        prices.computeIfAbsent(key, any -> new TreeMap<>()).put(day.getSaleDate(),
                                day.getGross().doubleValue() / day.getQuantity().doubleValue());
                    }
                }
            }
            department.values().removeIf(gross -> gross <= 0);
            for (ProduceSalesRepository.PromoPeriod promo : sales.findPromotions(storeId, itm8s, range.historyFrom(),
                    range.to())) {
                LocalDate from = max(promo.getDateFrom(), range.historyFrom());
                LocalDate to = min(promo.getDateTo(), range.to());
                if (!from.isAfter(to)) {
                    (promo.getLeaflet() ? leaflets : promotions)
                            .computeIfAbsent(keys.get(promo.getItm8()).kindId(), kind -> new HashSet<>())
                            .addAll(from.datesUntil(to.plusDays(1)).toList());
                }
                if (promo.getPrice() != null) {
                    offers.add(offer(articles.get(promo.getItm8()), promo.getDateFrom(), promo.getDateTo(),
                            promo.getPrice(), promo.getRegularPrice(), false));
                }
            }
            offers.addAll(leafletOffers(storeId, articles, range));
        }
        Map<Key, Set<LocalDate>> discounts = new HashMap<>();
        prices.forEach((key, days) -> discounts.put(key, ProduceDemand.discountDays(days)));
        return new StoreData(articles, keys, new StoreSales(department, byKind, promotions, discounts, Map.of()),
                leaflets, offers);
    }

    /**
     * Ceny z gazetek sklepu, z kartą, gdy pozycja ją ma: na liście promocji jest wtedy tylko cena z półki (marchew 0,99 zł z
     * kartą stoi na niej jako podwyżka z 2,99 na 3,99). Oferta wielosztukowa bez ceny za sztukę nie ma znanej ceny.
     */
    private List<PromoLift.Offer> leafletOffers(UUID storeId, Map<String, ProduceArticle> articles, Range range) {
        List<PromoLift.Offer> offers = new ArrayList<>();
        for (PromoLeafletLineRepository.ArticlePrice line : promoLines.findArticlePrices(storeId,
                itm8s(articles.values()), range.from(), range.to())) {
            ProduceArticle article = articles.get(line.getItm8());
            BigDecimal card = price(line.getClientPrice());
            BigDecimal price = card != null || line.getMegaKind() != null ? card : line.getPrice();
            if (article != null && price != null) {
                offers.add(offer(article, line.getDateFrom(), line.getDateTo(), price, null, true));
            }
        }
        return offers;
    }

    private static PromoLift.Offer offer(ProduceArticle article, LocalDate from, LocalDate to, BigDecimal price,
            BigDecimal regular, boolean leaflet) {
        double factor = article.factor().doubleValue();
        return new PromoLift.Offer(article.itm8(), from, to, price.doubleValue() / factor,
                regular == null ? 0 : regular.doubleValue() / factor, leaflet);
    }

    /** Cena z pliku gazetki („0,99”) albo {@code null}, gdy to nie sama liczba. */
    private static BigDecimal price(String text) {
        String value = text == null ? "" : text.strip().replace(',', '.');
        return value.matches("[0-9]{1,6}([.][0-9]{1,4})?") ? new BigDecimal(value) : null;
    }

    /**
     * Gazetka jest krajowa, a każdy sklep wgrywa ją sam, zwykle dopiero tuż przed startem. Dzień promocji rodzaju znany w
     * jednym sklepie liczy się więc w każdym: inaczej zamówienie na pierwsze dni promocji byłoby za małe.
     */
    private static void shareLeaflets(List<StoreData> all) {
        for (StoreData from : all) {
            for (StoreData to : all) {
                from.leaflets().forEach((kind, days) -> to.sales().promotions()
                        .computeIfAbsent(kind, any -> new HashSet<>()).addAll(days));
            }
        }
    }

    /**
     * Zapowiedzi z formularzy IMC znamy 2-3 tygodnie przed startem, zanim ktokolwiek wgra gazetkę. Te same dni z gazetki
     * niczego nie dublują, bo dzień promocji rodzaju jest w zbiorze raz.
     */
    private static void announce(List<StoreData> all, List<ProduceLeafletLine> announced, Range range) {
        for (ProduceLeafletLine line : announced) {
            List<LocalDate> days = max(line.getForm().getValidFrom(), range.from())
                    .datesUntil(min(line.getForm().getValidTo(), range.to()).plusDays(1)).toList();
            all.forEach(store -> store.sales().promotions()
                    .computeIfAbsent(line.getKind().getId().toString(), any -> new HashSet<>()).addAll(days));
        }
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    private static String[] itm8s(Collection<ProduceArticle> articles) {
        return articles.stream().map(ProduceArticle::itm8).toArray(String[]::new);
    }

    private static BigDecimal[] factors(Collection<ProduceArticle> articles) {
        return articles.stream().map(ProduceArticle::factor).toArray(BigDecimal[]::new);
    }

    private static int[] months(ProduceKind kind) {
        return kind.isDescribed() ? kind.getMonthDemand().stream().mapToInt(Integer::intValue).toArray() : null;
    }

    private static BigDecimal scaled(double value, int scale) {
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP);
    }

    private static BigDecimal percent(double share) {
        return scaled(share * 100, 1);
    }

    /** Liczenie wszystkich rodzajów jednego zamówienia. */
    private final class Calculation {

        private final StoreData own;
        private final Map<String, ProduceKind> active;
        private final LocalDate asOf;
        private final LocalDate deliveryDate;
        private final List<LocalDate> coverDays;
        /** Dzień raportu ze stanami albo {@code null}, gdy liczymy bez stanów. */
        private final LocalDate stockDay;
        /** Dni od ostatniej znanej sprzedaży (najwcześniej od dnia stanów) do dostawy. */
        private final List<LocalDate> beforeDays;
        /** Czy dni zamówienia już minęły i znamy ich prawdziwą sprzedaż. */
        private final boolean finished;
        private final ProduceDemand demand;
        private final Map<String, ProduceSalesRepository.ArticleSales> articleSales;
        private final Map<String, Loss> losses = new HashMap<>();
        /** Wydania wewnętrzne rodzajów dzień po dniu, razem z dniami zamówienia, jeśli już minęły. */
        private final Map<Key, NavigableMap<LocalDate, Double>> used = new HashMap<>();
        /** Z ilu dni znamy straty; sprzedaż do procentu strat bierzemy z tych samych dni. */
        private final int lossDays;
        private final Set<String> promoted;
        /** Zapowiedzi gazetki nachodzące na dni zamówienia, po rodzaju. */
        private final Map<UUID, List<ProduceLeafletLine>> announcements;
        private final Set<Key> keys = new HashSet<>();

        Calculation(UUID storeId, StoreData own, List<StoreData> others, Map<String, ProduceKind> active,
                LocalDate asOf, LocalDate deliveryDate, List<LocalDate> coverDays, LocalDate stockDay,
                LocalDate lastSale, List<ProduceLeafletLine> announced) {
            this.own = own;
            this.active = active;
            this.asOf = asOf;
            this.deliveryDate = deliveryDate;
            this.coverDays = coverDays;
            this.stockDay = stockDay;
            this.beforeDays = stockDay == null ? List.of()
                    : openDays(storeId, max(asOf.plusDays(1), stockDay), deliveryDate.minusDays(1));
            this.finished = !lastSale.isBefore(coverDays.getLast());
            NavigableMap<LocalDate, Double> department = new TreeMap<>();
            sales.findDepartmentDays(storeId, asOf.minusDays(ProduceDemand.TRADING_SUNDAY_DAYS), asOf)
                    .forEach(day -> department.put(day.getSaleDate(), day.getGross().doubleValue()));
            keys.addAll(own.keys().values());
            others.forEach(store -> keys.addAll(store.keys().values()));

            Collection<ProduceArticle> articles = own.articles().values();
            String[] itm8s = itm8s(articles);
            LocalDate from = asOf.minusDays(ProduceDemand.RECENT_DAYS - 1L);
            LocalDate lossFrom = sales.findFirstLossDate(storeId).map(first -> max(first, from))
                    .filter(first -> !first.isAfter(asOf)).orElse(null);
            this.lossDays = lossFrom == null ? 0 : (int) ChronoUnit.DAYS.between(lossFrom, asOf) + 1;
            this.articleSales = sales.findArticleSales(storeId, itm8s, factors(articles), from, asOf,
                    lossFrom == null ? asOf.plusDays(1) : lossFrom).stream()
                    .collect(Collectors.toMap(ProduceSalesRepository.ArticleSales::getItm8, Function.identity()));
            this.demand = new ProduceDemand(own.sales().withLifts(lifts(others, announced, from)),
                    others.stream().map(StoreData::sales).toList(), asOf, coverDays.getLast(),
                    ProduceDemand.tradingSundayFactor(department, asOf));
            loadIssues(sales.findIssues(storeId, itm8s, from, max(asOf, coverDays.getLast())));
            this.promoted = sales.findPromotions(storeId, itm8s, coverDays.getFirst(), coverDays.getLast()).stream()
                    .map(ProduceSalesRepository.PromoPeriod::getItm8)
                    .collect(Collectors.toCollection(HashSet::new));
            this.announcements = announced.stream()
                    .filter(line -> coverDays.stream().anyMatch(day -> !day.isBefore(line.getForm().getValidFrom())
                            && !day.isAfter(line.getForm().getValidTo())))
                    .collect(Collectors.groupingBy(line -> line.getKind().getId()));
            // Artykuł z zapowiedzi poznajemy po nazwie, bo formularz ma dopiero przyszły kod.
            Set<String> announcedNames = announcements.values().stream().flatMap(List::stream)
                    .flatMap(line -> line.getNameKeys().stream()).collect(Collectors.toSet());
            articles.stream().filter(article -> announcedNames.contains(ProduceCalendarService.key(article.name())))
                    .forEach(article -> promoted.add(article.itm8()));
        }

        /** Mnożniki dni promocji z cen znanych z góry, od ostatnich tygodni do końca zamówienia. */
        private Map<Key, Map<LocalDate, Double>> lifts(List<StoreData> others, List<ProduceLeafletLine> announced,
                LocalDate from) {
            Map<Key, List<PromoLift.Offer>> offers = new HashMap<>();
            Stream.concat(own.offers().stream(), announcedOffers(announced)).forEach(offer -> offers
                    .computeIfAbsent(own.keys().get(offer.itm8()), any -> new ArrayList<>()).add(offer));
            List<LocalDate> days = from.datesUntil(max(asOf, coverDays.getLast()).plusDays(1)).toList();
            Map<Key, Map<LocalDate, Double>> national = new HashMap<>();
            for (StoreData store : others) {
                for (PromoLift.Offer offer : store.offers()) {
                    if (offer.leaflet()) {
                        Map<LocalDate, Double> prices = national.computeIfAbsent(store.keys().get(offer.itm8()),
                                any -> new HashMap<>());
                        max(offer.from(), from).datesUntil(max(min(offer.to(), days.getLast()).plusDays(1),
                                max(offer.from(), from))).forEach(day -> prices.merge(day, offer.price(), Math::min));
                    }
                }
            }
            Map<Key, List<PromoLift.Article>> articles = own.articles().values().stream()
                    .collect(Collectors.groupingBy(article -> own.keys().get(article.itm8()),
                            Collectors.mapping(this::promoArticle, Collectors.toList())));
            Map<Key, Map<LocalDate, Double>> result = new HashMap<>();
            articles.forEach((key, list) -> {
                if (offers.containsKey(key) || national.containsKey(key)) {
                    result.put(key, PromoLift.of(list, offers.getOrDefault(key, List.of()),
                            national.getOrDefault(key, Map.of()), days));
                }
            });
            return result;
        }

        private PromoLift.Article promoArticle(ProduceArticle article) {
            ProduceSalesRepository.ArticleSales row = articleSales.get(article.itm8());
            return new PromoLift.Article(article.itm8(), row == null ? 0 : Math.max(row.getQuantity().doubleValue(), 0),
                    row == null || row.getRegularPrice() == null ? 0 : row.getRegularPrice().doubleValue());
        }

        /** Ceny z formularzy SOWA, znane 2-3 tygodnie przed gazetką; artykuł poznajemy po nazwie. */
        private Stream<PromoLift.Offer> announcedOffers(List<ProduceLeafletLine> announced) {
            Map<String, List<ProduceArticle>> byName = own.articles().values().stream()
                    .collect(Collectors.groupingBy(article -> ProduceCalendarService.key(article.name())));
            return announced.stream().filter(line -> line.getCardPrice() != null || line.getSalePrice() != null)
                    .flatMap(line -> line.getNameKeys().stream()
                            .flatMap(name -> byName.getOrDefault(name, List.of()).stream())
                            .map(article -> offer(article, line.getForm().getValidFrom(), line.getForm().getValidTo(),
                                    line.getCardPrice() != null ? line.getCardPrice() : line.getSalePrice(), null, true)));
        }

        private void loadIssues(List<ProduceSalesRepository.ArticleIssue> issues) {
            Map<Key, Double> monthly = new HashMap<>();
            articleSales.forEach((itm8, row) -> monthly.merge(own.keys().get(itm8),
                    row.getQuantity().doubleValue() * TYPO_DAYS / ProduceDemand.RECENT_DAYS, Double::sum));
            for (ProduceSalesRepository.ArticleIssue issue : issues) {
                Key key = own.keys().get(issue.getItm8());
                double quantity = issue.getQuantity().doubleValue()
                        * own.articles().get(issue.getItm8()).factor().doubleValue();
                double value = issue.getValue().doubleValue();
                if (Math.abs(value) >= TYPO_VALUE && Math.abs(quantity) > monthly.getOrDefault(key, 0d)) {
                    continue;
                }
                if (!issue.getLoss()) {
                    used.computeIfAbsent(key, any -> new TreeMap<>()).merge(issue.getDay(), quantity, Double::sum);
                } else if (!issue.getDay().isAfter(asOf)) {
                    losses.merge(issue.getItm8(), new Loss(quantity, value),
                            (a, b) -> new Loss(a.quantity() + b.quantity(), a.value() + b.value()));
                }
            }
            losses.replaceAll((itm8, loss) -> new Loss(Math.max(loss.quantity(), 0), loss.value()));
        }

        double lossValue() {
            return losses.values().stream().mapToDouble(Loss::value).sum();
        }

        double costValue() {
            return articleSales.values().stream().mapToDouble(row -> row.getLossPeriodCost().doubleValue()).sum();
        }

        List<ProduceOrderProposal.Item> items(Predicate<ProduceKind> wanted) {
            Map<Key, Forecast> forecasts = new HashMap<>();
            for (Key key : keys) {
                if (!wanted.test(active.get(key.kindId()))) {
                    continue;
                }
                Forecast forecast = demand.forecast(key, months(active.get(key.kindId())), coverDays);
                if (forecast != null) {
                    forecasts.put(key, forecast);
                }
            }
            List<ProduceOrderProposal.Item> items = new ArrayList<>();
            forecasts.forEach((key, forecast) -> {
                ProduceKind kind = active.get(key.kindId());
                // Ziemniaki na wagę zastępują te na sztuki z innych sklepów: drugi wiersz zamówiłby towar dwa razy.
                Forecast otherUnit = forecasts.get(new Key(key.kindId(), !key.kilograms()));
                boolean soldInOtherUnit = otherUnit != null && (otherUnit.basis() == Basis.RECENT
                        || otherUnit.basis() == forecast.basis() && !key.kilograms());
                if (forecast.basis() == Basis.RECENT || !soldInOtherUnit && isOffered(kind, forecast)) {
                    items.add(item(key, kind, forecast));
                }
            });
            items.sort(Comparator.comparing(ProduceOrderProposal.Item::category)
                    .thenComparing(ProduceOrderProposal.Item::name)
                    .thenComparing(ProduceOrderProposal.Item::kilograms, Comparator.reverseOrder()));
            return items;
        }

        /** Rodzaj, którego teraz nie mamy, tylko w sezonie, a niszowy dopiero, gdy ma go więcej niż jeden sklep. */
        private boolean isOffered(ProduceKind kind, Forecast forecast) {
            boolean inSeason = !kind.isDescribed() || ProduceSeason.demand(months(kind), deliveryDate) >= IN_SEASON;
            return inSeason && (kind.isCore() || forecast.basis() == Basis.LAST_YEAR || forecast.sellingStores() > 1);
        }

        private ProduceOrderProposal.Item item(Key key, ProduceKind kind, Forecast forecast) {
            List<ProduceArticle> articles = own.articles().values().stream()
                    .filter(article -> key.equals(own.keys().get(article.itm8()))).toList();
            double sold = 0;
            double cost = 0;
            double soldWithLosses = 0;
            double lossQuantity = 0;
            double lossValue = 0;
            for (ProduceArticle article : articles) {
                ProduceSalesRepository.ArticleSales row = articleSales.get(article.itm8());
                if (row != null) {
                    sold += row.getQuantity().doubleValue();
                    cost += row.getCost().doubleValue();
                    soldWithLosses += row.getLossPeriodQuantity().doubleValue();
                }
                Loss loss = losses.getOrDefault(article.itm8(), Loss.NONE);
                lossQuantity += loss.quantity();
                lossValue += loss.value();
            }
            sold = Math.max(sold, 0);
            soldWithLosses = Math.max(soldWithLosses, 0);
            NavigableMap<LocalDate, Double> issued = used.getOrDefault(key, new TreeMap<>());
            double usedWithLosses = lossDays == 0 ? 0 : Math.max(issued.subMap(asOf.minusDays(lossDays - 1L), true, asOf,
                    true).values().stream().mapToDouble(Double::doubleValue).sum(), 0);
            double lossShare = lossQuantity > 0 ? lossQuantity / (soldWithLosses + usedWithLosses + lossQuantity) : 0;
            double unitCost = sold > 0 && cost > 0 ? cost / sold : 0;
            double expected = forecast.sum(coverDays);
            double dailyUse = demand.dailyUse(issued);
            // Tylko informacja: kuchnia składa własne zamówienie, które sklep dokłada do tego, więc średnia liczyłaby ją drugi raz.
            double ownUse = dailyUse * coverDays.size();
            double lossFactor = stockDay == null ? OrderQuantity.lossFactor(lossShare) : 1;
            double quantity = expected * lossFactor;

            Double stock = null;
            Double atDelivery = null;
            Double buffer = null;
            if (stockDay != null) {
                stock = articles.stream().filter(article -> article.stock() != null)
                        .mapToDouble(article -> article.stock().multiply(article.factor()).doubleValue()).sum();
                atDelivery = Math.max(Math.max(stock, 0) - soldBeforeDelivery(key, kind)
                        - dailyUse * beforeDays.size(), 0);
                buffer = OrderQuantity.buffer(forecast.deviation(), coverDays.size(), kind.getShelfLifeDays(), expected,
                        forecast.dailyNow());
                quantity += buffer - atDelivery;
            }
            BigDecimal order = OrderQuantity.round(quantity, key.kilograms());
            return new ProduceOrderProposal.Item(kind.getId(), kind.getName(), kind.getCategory(), key.kilograms(),
                    forecast.basis(), order, scaled(expected, 2), scaled(ownUse, 2),
                    coverDays.stream().map(day -> scaled(forecast.days().get(day), 2)).toList(),
                    forecast.basis() == Basis.RECENT ? scaled(forecast.dailyNow(), 2) : null,
                    scaled(forecast.seasonFactor(), 2), scaled(forecast.promoFactor(), 2),
                    soldWithLosses + usedWithLosses + lossQuantity > 0 ? percent(lossShare) : null, scaled(lossQuantity, 2),
                    scaled(lossValue, 2), scaled(lossFactor, 3), buffer == null ? null : scaled(buffer, 2),
                    stock == null ? null : scaled(stock, 2), atDelivery == null ? null : scaled(atDelivery, 2),
                    unitCost > 0 ? scaled(order.doubleValue() * unitCost, 2) : null,
                    finished ? scaled(actual(key, coverDays), 2) : null,
                    finished ? scaled(sum(issued, coverDays), 2) : null, kind.getShelfLifeDays(), kind.getNote(),
                    forecast.sellingStores(), List.copyOf(flags(kind, forecast, lossShare, stock)),
                    articles(articles, order, forecast.promoFactor()),
                    announcements.getOrDefault(kind.getId(), List.of()).stream().map(leafletMapper::toPromotion)
                            .toList());
        }

        /** Sprzedaż od dnia raportu ze stanami do dnia przed dostawą: znana i przewidywana. */
        private double soldBeforeDelivery(Key key, ProduceKind kind) {
            double known = stockDay.isAfter(asOf) ? 0 : actual(key, stockDay.datesUntil(asOf.plusDays(1)).toList());
            Forecast before = beforeDays.isEmpty() ? null : demand.forecast(key, months(kind), beforeDays);
            return known + (before == null ? 0 : before.sum(beforeDays));
        }

        private double actual(Key key, List<LocalDate> days) {
            NavigableMap<LocalDate, Double> sold = own.sales().kinds().get(key);
            return sold == null ? 0 : sum(sold, days);
        }

        private static double sum(NavigableMap<LocalDate, Double> quantities, List<LocalDate> days) {
            return days.stream().mapToDouble(day -> quantities.getOrDefault(day, 0d)).sum();
        }

        private Set<Flag> flags(ProduceKind kind, Forecast forecast, double lossShare, Double stock) {
            Set<Flag> flags = EnumSet.noneOf(Flag.class);
            if (forecast.promoFactor() > 1) {
                flags.add(Flag.PROMOTION);
            }
            if (kind.isDescribed()) {
                double change = ProduceSeason.demand(months(kind), deliveryDate.plusDays(SEASON_AHEAD_DAYS))
                        - ProduceSeason.demand(months(kind), deliveryDate);
                if (change >= SEASON_CHANGE) {
                    flags.add(Flag.SEASON_STARTS);
                } else if (change <= -SEASON_CHANGE) {
                    flags.add(Flag.SEASON_ENDS);
                }
            }
            if (lossShare > OrderQuantity.ACCEPTED_LOSS) {
                flags.add(Flag.HIGH_LOSS);
            }
            if (forecast.basis() == Basis.RECENT) {
                if (forecast.silentDays() >= SILENT_DAYS
                        && forecast.silentDays() * forecast.dailyNow() >= SILENT_QUANTITY) {
                    flags.add(Flag.OUT_OF_STOCK);
                }
                if (forecast.dailyNow() * 7 < RARE_WEEKLY) {
                    flags.add(Flag.RARE);
                }
            }
            if (stock != null && stock < 0) {
                flags.add(Flag.NEGATIVE_STOCK);
            }
            if (forecast.yearAgoDays() == 0) {
                flags.add(Flag.NO_HISTORY);
            }
            return flags;
        }

        /**
         * Artykuły rodzaju sprzedawane, wyrzucane albo na stanie, z podziałem zamówienia według sprzedaży z 14 dni.
         * Artykuły rodzaju z tym samym EAN-em to jeden towar pod nowym kodem (np. lokalny ITM8 zamiast centralnego):
         * idą jednym wierszem z danymi aktywnego, ostatnio sprzedawanego, a sprzedaż i straty się sumują. Tylko w obrębie
         * rodzaju, bo krótkie kody sklepu bywają oddawane innym towarom.
         */
        private List<ProduceOrderProposal.Article> articles(List<ProduceArticle> articles, BigDecimal order,
                double promo) {
            Map<String, List<ProduceArticle>> groups = new LinkedHashMap<>();
            for (ProduceArticle article : articles) {
                groups.computeIfAbsent(article.ean() != null ? "e" + article.ean() : "i" + article.itm8(),
                        any -> new ArrayList<>()).add(article);
            }
            Map<List<ProduceArticle>, Double> weights = weights(groups.values(), promo);
            double total = weights.values().stream().mapToDouble(Double::doubleValue).sum();
            List<ProduceOrderProposal.Article> result = new ArrayList<>();
            for (List<ProduceArticle> group : groups.values()) {
                ProduceArticle article = group.stream().min(Comparator.comparing(ProduceArticle::active).reversed()
                        .thenComparing(this::lastSale, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(ProduceArticle::itm8)).orElseThrow();
                double sold = 0;
                double lossQuantity = 0;
                LocalDate lastSale = null;
                BigDecimal stock = null;
                boolean promotion = false;
                boolean anySales = false;
                for (ProduceArticle member : group) {
                    ProduceSalesRepository.ArticleSales row = articleSales.get(member.itm8());
                    if (row != null) {
                        anySales = true;
                        sold += row.getLossPeriodQuantity().doubleValue();
                        lastSale = lastSale == null || row.getLastSale().isAfter(lastSale) ? row.getLastSale()
                                : lastSale;
                    }
                    lossQuantity += losses.getOrDefault(member.itm8(), Loss.NONE).quantity();
                    if (member.stock() != null) {
                        BigDecimal units = member.stock().multiply(member.factor())
                                .divide(article.factor(), 3, RoundingMode.HALF_UP);
                        stock = stock == null ? units : stock.add(units);
                    }
                    promotion |= promoted.contains(member.itm8());
                }
                boolean inStock = group.stream()
                        .anyMatch(member -> member.active() && member.stock() != null && member.stock().signum() != 0);
                if (!anySales && lossQuantity == 0 && !inStock) {
                    continue;
                }
                sold = Math.max(sold, 0);
                double factor = article.factor().doubleValue();
                double share = total > 0 ? weights.get(group) / total : 0;
                result.add(new ProduceOrderProposal.Article(article.itm8(), article.name(), article.brand(),
                        article.weighed(), article.kilograms() && !article.weighed() ? article.factor() : null,
                        total > 0 ? OrderQuantity.round(order.doubleValue() * share / factor, article.weighed()) : null,
                        percent(share), lastSale, group.size() == 1 ? article.stock() : stock,
                        scaled(lossQuantity / factor, article.weighed() ? 2 : 0),
                        sold + lossQuantity > 0 ? percent(lossQuantity / (sold + lossQuantity)) : null, promotion,
                        isNew(group)));
            }
            result.sort(Comparator.comparing(ProduceOrderProposal.Article::share).reversed()
                    .thenComparing(ProduceOrderProposal.Article::name));
            return result;
        }

        /**
         * Waga towaru w podziale zamówienia: sprzedaż z 14 dni, a towaru w promocji w dniach zamówienia razy mnożnik
         * promocji rodzaju, bo klienci przechodzą na niego z pozostałych. Towar bez sprzedaży, ale w promocji albo nowy na
         * stanie (pierwsza dostawa), dostaje tyle, co przeciętny sprzedawany towar rodzaju. Bez tego nowy pomidor
         * karbowany w promocji dostał w 10023 (dostawa 19.12.2026) 0 kg, a cała ilość rodzaju poszła na stary. Mnożnik
         * także dla towaru bez sprzedaży przesadzał (55% rodzaju przy promocji tylko w niedzielę); ten wariant był
         * najlepszy z sześciu sprawdzonych na 30 dostawach 10023.
         */
        private Map<List<ProduceArticle>, Double> weights(Collection<List<ProduceArticle>> groups, double promo) {
            Map<List<ProduceArticle>, Double> recent = new IdentityHashMap<>();
            for (List<ProduceArticle> group : groups) {
                recent.put(group, group.stream().mapToDouble(this::recentQuantity).sum());
            }
            double typical = recent.values().stream().mapToDouble(Double::doubleValue).filter(value -> value > 0)
                    .average().orElse(0);
            Map<List<ProduceArticle>, Double> weights = new IdentityHashMap<>();
            for (List<ProduceArticle> group : groups) {
                double weight = recent.get(group);
                boolean promotion = group.stream().anyMatch(member -> promoted.contains(member.itm8()));
                if (weight == 0 && (promotion || isNew(group))) {
                    weight = typical;
                } else if (promotion && promo > 1) {
                    weight *= promo;
                }
                weights.put(group, weight);
            }
            return weights;
        }

        /** Towar, który jeszcze się nie sprzedawał, a jest aktywny i na stanie: zwykle pierwsza dostawa. */
        private boolean isNew(List<ProduceArticle> group) {
            return group.stream().noneMatch(ProduceArticle::sold) && group.stream().noneMatch(
                    member -> articleSales.containsKey(member.itm8())) && group.stream().anyMatch(
                            member -> member.active() && member.stock() != null && member.stock().signum() > 0);
        }

        private LocalDate lastSale(ProduceArticle article) {
            ProduceSalesRepository.ArticleSales row = articleSales.get(article.itm8());
            return row == null ? null : row.getLastSale();
        }

        private double recentQuantity(ProduceArticle article) {
            ProduceSalesRepository.ArticleSales row = articleSales.get(article.itm8());
            return row == null ? 0 : Math.max(row.getRecentQuantity().doubleValue(), 0);
        }
    }
}
