package com.intermanage.backend.offer.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.offer.component.OfferUnits;
import com.intermanage.backend.offer.component.OfferUnits.Units;
import com.intermanage.backend.offer.dto.OfferItemFilter;
import com.intermanage.backend.offer.dto.OfferItemPage;
import com.intermanage.backend.offer.dto.OfferItemResponse;
import com.intermanage.backend.offer.dto.OfferItemResponse.Article;
import com.intermanage.backend.offer.dto.OfferItemResponse.Potential;
import com.intermanage.backend.offer.dto.OfferItemResponse.Purchase;
import com.intermanage.backend.offer.dto.OfferItemResponse.StoreView;
import com.intermanage.backend.offer.dto.OfferPriceResponse;
import com.intermanage.backend.offer.dto.OfferSettings;
import com.intermanage.backend.offer.entity.OfferProduct;
import com.intermanage.backend.offer.entity.OfferSender;
import com.intermanage.backend.offer.mapper.SupplierOfferMapper;
import com.intermanage.backend.offer.repository.OfferSenderRepository;
import com.intermanage.backend.offer.service.OfferStoreDataService.StoreDelivery;
import com.intermanage.backend.offer.service.OfferStoreDataService.StoreItem;
import com.intermanage.backend.product.service.ProductPhotoStore;
import com.intermanage.backend.product.service.ProductPhotoStore.StoredPhoto;
import com.intermanage.backend.store.dto.StoreSummary;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StorePartnerRepository;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.store.service.StoreService;

/**
 * Zamawiacz: towary wszystkich hurtowni obok tego, co wie o nich sklep i sklepy z nim zaprzyjaźnione. Sklep
 * zaprzyjaźniony widać zawsze (zgodził się na to, przyjmując zaproszenie), a jego statystyki otwiera tylko konto z
 * dostępem do niego.
 */
@Service
public class OfferBoardService {

    private static final int PAGE_SIZE = 60;
    private static final int PURCHASES = 3;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** Taniej o tyle procent mimo przeliczenia na sztuki: wyprzedaż, krótki termin albo inne opakowanie. */
    private static final BigDecimal SUSPICIOUS = BigDecimal.valueOf(-60);

    private final OfferStoreDataService data;
    private final OfferSettingsService settings;
    private final OfferSenderRepository senders;
    private final StoreRepository stores;
    private final StorePartnerRepository partners;
    private final StoreService storeService;
    private final AppUserRepository users;
    private final ProductPhotoStore photos;
    private final SupplierOfferMapper mapper;
    private final TransactionTemplate transaction;

    public OfferBoardService(OfferStoreDataService data, OfferSettingsService settings, OfferSenderRepository senders,
            StoreRepository stores, StorePartnerRepository partners, StoreService storeService,
            AppUserRepository users, ProductPhotoStore photos, SupplierOfferMapper mapper,
            PlatformTransactionManager transactions) {
        this.data = data;
        this.settings = settings;
        this.senders = senders;
        this.stores = stores;
        this.partners = partners;
        this.storeService = storeService;
        this.users = users;
        this.photos = photos;
        this.mapper = mapper;
        this.transaction = new TransactionTemplate(transactions);
        this.transaction.setReadOnly(true);
    }

    /** Sklep z danymi o towarach; pierwszy na liście to nasz. */
    private record Side(UUID id, String number, String name, boolean own, boolean accessible,
            Map<String, StoreItem> items) {
    }

    private record Found(Side side, StoreItem item) {
    }

    /** Towar hurtowni z ceną za sztukę; {@code pieces}: za tyle sztuk jest cena hurtowni (puste: cena za kilogram). */
    private record Priced(OfferProduct product, BigDecimal price, Integer pieces) {
    }

    /** Wiersz przed wycięciem strony: to, po czym filtrujemy i sortujemy. */
    private record Row(String key, List<Priced> offers, int pieces, StoreItem own, List<Found> found, boolean cadencier,
            BigDecimal basePrice, BigDecimal baseDifference, Purchase reference, BigDecimal difference,
            Potential potential, BigDecimal margin) {

        OfferProduct best() {
            return offers.getFirst().product();
        }

        BigDecimal price() {
            return offers.getFirst().price();
        }

        boolean suspicious() {
            return difference != null && difference.compareTo(SUSPICIOUS) <= 0;
        }

        boolean cheaperThanBase(BigDecimal percent) {
            return baseDifference != null && baseDifference.compareTo(percent.negate()) <= 0;
        }

        /** Dużo tańszy od ostatniego zakupu albo oznaczony przez hurtownię jako przecena (zwykle krótki termin). */
        boolean deal(BigDecimal percent) {
            return difference != null && difference.compareTo(percent.negate()) <= 0
                    || best().getName().toLowerCase(Locale.ROOT).contains("przecena");
        }

        BigDecimal weekly() {
            return own != null && own.weekly() != null ? own.weekly() : potential != null ? potential.weekly() : null;
        }
    }

    public OfferItemPage items(UUID storeId, UUID userId, OfferItemFilter filter) {
        OfferSettings limits = settings.get(storeId);
        Map<UUID, String> senderNames = senders.findByDeletedAtIsNullOrderByName().stream()
                .collect(Collectors.toMap(OfferSender::getId, OfferSender::getName));
        List<Side> sides = sides(storeId, userId);

        Map<String, List<OfferProduct>> byKey = new LinkedHashMap<>();
        for (OfferProduct product : data.offered()) {
            if (senderNames.containsKey(product.getSenderId())
                    && (filter.senders().isEmpty() || filter.senders().contains(product.getSenderId()))) {
                byKey.computeIfAbsent(groupKey(product), key -> new ArrayList<>(1)).add(product);
            }
        }
        List<String> words = words(filter.query());
        List<Row> rows = byKey.entrySet().stream()
                .filter(entry -> inNomenclature(entry.getValue(), filter.nomenclatures()))
                .map(entry -> row(entry.getKey(), entry.getValue(), sides))
                .filter(row -> filter.known() == OfferItemFilter.Known.ALL
                        || (row.own() != null) == (filter.known() == OfferItemFilter.Known.KNOWN))
                .filter(row -> words.isEmpty() || matches(row, words))
                .toList();

        int hidden = 0;
        if (filter.cadencier() != OfferItemFilter.Cadencier.ALL) {
            boolean only = filter.cadencier() == OfferItemFilter.Cadencier.ONLY;
            List<Row> kept = rows.stream().filter(row -> only ? row.cadencier()
                    : !row.cadencier() || row.cheaperThanBase(limits.baseDiscountPercent())).toList();
            hidden = only ? 0 : rows.size() - kept.size();
            rows = kept;
        }
        int deals = (int) rows.stream().filter(row -> row.deal(limits.dealPercent())).count();
        if (filter.deals() != OfferItemFilter.Deals.ALL) {
            boolean only = filter.deals() == OfferItemFilter.Deals.ONLY;
            rows = rows.stream().filter(row -> row.deal(limits.dealPercent()) == only).toList();
        }
        List<Row> sorted = rows.stream().sorted(order(filter)).toList();
        int from = Math.min(filter.page() * PAGE_SIZE, sorted.size());
        int to = Math.min(from + PAGE_SIZE, sorted.size());
        List<Row> page = sorted.subList(from, to);

        List<String> eans = page.stream().map(row -> row.best().getEan()).filter(Objects::nonNull).distinct().toList();
        Map<String, StoredPhoto> stored = eans.isEmpty() ? Map.of() : photos.stored(eans);
        boolean pending = stored.values().stream().anyMatch(photo -> !photo.checked());
        if (pending) {
            photos.refreshInBackground(eans);
        }
        return new OfferItemPage(page.stream().map(row -> response(row, senderNames, limits,
                row.best().getEan() == null ? null : stored.get(row.best().getEan()))).toList(),
                sorted.size(), deals, hidden, to < sorted.size(), pending);
    }

    /** Nasz sklep i aktywne zaprzyjaźnione; dane liczą się naraz, a nie po kolei, i bez otwartej transakcji. */
    private List<Side> sides(UUID storeId, UUID userId) {
        List<Side> sides = transaction.execute(status -> {
            Store own = stores.findById(storeId)
                    .orElseThrow(() -> ApiException.notFound("Nie ma takiego sklepu."));
            AppUser user = users.findById(userId).orElseThrow(() -> ApiException.forbidden("Brak dostępu"));
            Set<UUID> accessible = storeService.accessibleStores(user).stream().map(StoreSummary::id)
                    .collect(Collectors.toSet());
            List<Store> all = new ArrayList<>(List.of(own));
            partners.findActive(storeId).stream().filter(pair -> pair.getAcceptedAt() != null)
                    .map(pair -> pair.otherThan(storeId)).filter(Store::isActive)
                    .sorted(Comparator.comparing(Store::getNumber)).forEach(all::add);
            return all.stream().map(store -> new Side(store.getId(), store.getNumber(), store.getName(),
                    store.getId().equals(storeId), accessible.contains(store.getId()), Map.of())).toList();
        });
        data.prepare(sides.stream().map(Side::id).toList());
        return sides.stream().map(side -> new Side(side.id(), side.number(), side.name(), side.own(),
                side.accessible(), data.of(side.id()))).toList();
    }

    /** Ten sam EAN u kilku hurtowni to jeden wiersz; bez wspólnego kodu towar zna tylko jego hurtownia. */
    private static String groupKey(OfferProduct product) {
        return OfferStoreDataService.shared(product.getItemKey()) ? product.getItemKey()
                : product.getSenderId() + ":" + product.getItemKey();
    }

    private static boolean inNomenclature(List<OfferProduct> offers, List<String> codes) {
        return codes.isEmpty() || offers.stream().map(OfferProduct::getSubfamilyCode).filter(Objects::nonNull)
                .anyMatch(code -> codes.stream().anyMatch(code::startsWith));
    }

    private static Row row(String key, List<OfferProduct> products, List<Side> sides) {
        List<Found> found = new ArrayList<>();
        for (Side side : sides) {
            StoreItem item = side.items().get(key);
            if (item != null) {
                found.add(new Found(side, item));
            }
        }
        StoreItem own = !found.isEmpty() && found.getFirst().side().own() ? found.getFirst().item() : null;
        Purchase articlePrice = reference(own, found);
        List<String> names = found.stream().map(one -> one.item().name()).toList();
        List<Units> units = products.stream().map(product -> OfferUnits.resolve(product.getName(), product.getUnit(),
                product.getNetPrice(), product.getPackSize(), articlePrice == null ? null : articlePrice.price(),
                names)).toList();
        int pieces = units.stream().mapToInt(Units::articlePieces).max().orElse(1);
        List<Priced> offers = IntStream.range(0, products.size())
                .mapToObj(i -> priced(products.get(i), units.get(i), pieces))
                .sorted(Comparator.comparing(Priced::price, Comparator.nullsLast(Comparator.naturalOrder()))).toList();
        if (pieces > 1) {
            found.replaceAll(one -> new Found(one.side(), one.item().perPiece(pieces)));
            own = own == null ? null : found.getFirst().item();
        }
        BigDecimal price = offers.getFirst().price();
        BigDecimal vatRate = offers.getFirst().product().getVatRate();

        // Cadencier obowiązuje w całej sieci, więc towar, którego jeszcze nie mamy, ocenia lista sklepu obok.
        boolean cadencier = own != null ? own.cadencier() : found.stream().anyMatch(one -> one.item().cadencier());
        BigDecimal base = found.stream().map(one -> one.item().cadencierPrice()).filter(Objects::nonNull).findFirst()
                .or(() -> found.stream().flatMap(one -> one.item().deliveries().stream()).filter(StoreDelivery::base)
                        .max(Comparator.comparing(StoreDelivery::date)).map(StoreDelivery::price))
                .orElse(null);
        Purchase reference = reference(own, found);
        Potential potential = own != null && own.weekly() != null ? null : found.stream()
                .filter(one -> !one.side().own() && one.item().weekly() != null)
                .max(Comparator.comparing(one -> one.item().weekly()))
                .map(one -> new Potential(one.side().number(), one.item().weekly(), one.item().inStockDays()))
                .orElse(null);
        return new Row(key, offers, pieces, own, found, cadencier, base, difference(price, base), reference,
                reference == null ? null : difference(price, reference.price()), potential,
                own == null ? null : margin(own.salePrice(), vatRate, price));
    }

    private static Priced priced(OfferProduct product, Units units, int articlePieces) {
        if (product.getNetPrice() == null) {
            return new Priced(product, null, null);
        }
        BigDecimal count = BigDecimal.valueOf(articlePieces);
        int pieces = count.divide(units.factor(), 0, RoundingMode.HALF_UP).intValue();
        return new Priced(product, product.getNetPrice().multiply(units.factor()).divide(count, 4,
                RoundingMode.HALF_UP).stripTrailingZeros(), pieces < 1 ? null : pieces);
    }

    /** Nasza ostatnia dostawa od kogokolwiek, bez niej cena z kartoteki, a na końcu najnowsza dostawa sklepu obok. */
    private static Purchase reference(StoreItem own, List<Found> found) {
        if (own != null) {
            Side side = found.getFirst().side();
            if (!own.deliveries().isEmpty()) {
                return purchase(side, own.deliveries().getFirst());
            }
            if (own.purchasePrice() != null && own.purchasePrice().signum() > 0) {
                return new Purchase(side.number(), true, null, null, own.purchasePrice(), null, false);
            }
        }
        return purchases(found).findFirst().orElse(null);
    }

    /** Dostawy wszystkich sklepów od najnowszej; przy tym samym dniu najpierw nasza. */
    private static Stream<Purchase> purchases(List<Found> found) {
        return found.stream().flatMap(one -> one.item().deliveries().stream().map(row -> purchase(one.side(), row)))
                .sorted(Comparator.comparing(Purchase::date).reversed());
    }

    private static Purchase purchase(Side side, StoreDelivery delivery) {
        return new Purchase(side.number(), side.own(), delivery.supplierName(), delivery.date(), delivery.price(),
                delivery.quantity(), delivery.base());
    }

    /** Trzy ostatnie zakupy, każdy od innego dostawcy; kody dostawców sklepy mają własne, więc porównujemy nazwy. */
    private static List<Purchase> lastPurchases(List<Found> found) {
        Set<String> suppliers = new HashSet<>();
        return purchases(found).filter(one -> suppliers.add(one.base() ? "BAZA"
                : one.supplierName() == null ? "" : ReportText.normalize(one.supplierName())))
                .limit(PURCHASES).toList();
    }

    private static BigDecimal difference(BigDecimal price, BigDecimal reference) {
        return price == null || price.signum() <= 0 || reference == null || reference.signum() <= 0 ? null
                : price.subtract(reference).multiply(HUNDRED).divide(reference, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal margin(BigDecimal salePrice, BigDecimal vatRate, BigDecimal purchase) {
        return salePrice == null || salePrice.signum() <= 0 || vatRate == null || purchase == null
                || purchase.signum() <= 0 ? null : Margin.percent(salePrice, vatRate, purchase, 2);
    }

    private static BigDecimal lastPrice(StoreItem item) {
        return item.deliveries().isEmpty() ? item.purchasePrice() : item.deliveries().getFirst().price();
    }

    /** Słowa zapytania bez polskich znaków; kod bez zer wiodących, bo hurtownia i kartoteka piszą je różnie. */
    private static List<String> words(String query) {
        String plain = query == null ? "" : ReportText.normalize(query);
        return plain.isEmpty() ? List.of() : Stream.of(plain.split(" "))
                .map(word -> word.matches("0+[0-9]{6,}") ? word.replaceFirst("^0+", "") : word).toList();
    }

    private static boolean matches(Row row, List<String> words) {
        StringBuilder text = new StringBuilder(row.key());
        row.offers().forEach(offer -> text.append(' ').append(offer.product().getName()).append(' ')
                .append(offer.product().getSupplierCode()));
        row.found().forEach(one -> text.append(' ').append(one.item().name()).append(' ')
                .append(one.item().itm8()));
        String plain = ReportText.normalize(text.toString());
        return words.stream().allMatch(plain::contains);
    }

    /** Brak wartości zawsze na końcu, w obie strony. */
    private static Comparator<Row> order(OfferItemFilter filter) {
        Comparator<Row> byName = Comparator.comparing(row -> row.best().getName(), String.CASE_INSENSITIVE_ORDER);
        Comparator<Row> order = switch (filter.sort()) {
            case NAME -> filter.descending() ? byName.reversed() : byName;
            case ROTATION -> by(Row::weekly, filter.descending());
            case NET_PRICE -> by(Row::price, filter.descending());
            case LAST_PRICE -> by(row -> row.reference() == null ? null : row.reference().price(),
                    filter.descending());
            case DIFFERENCE -> by(Row::difference, filter.descending());
            case STOCK -> by(row -> row.own() == null ? null : row.own().stock(), filter.descending());
            case SALE_PRICE -> by(row -> row.own() == null ? null : row.own().salePrice(), filter.descending());
            case MARGIN -> by(Row::margin, filter.descending());
        };
        return order.thenComparing(byName).thenComparing(row -> row.best().getId());
    }

    private static Comparator<Row> by(Function<Row, BigDecimal> value, boolean descending) {
        Comparator<BigDecimal> natural = descending ? Comparator.reverseOrder() : Comparator.naturalOrder();
        return Comparator.comparing(value, Comparator.nullsLast(natural));
    }

    private OfferItemResponse response(Row row, Map<UUID, String> senderNames, OfferSettings limits,
            StoredPhoto photo) {
        OfferProduct best = row.best();
        StoreItem own = row.own();
        List<OfferPriceResponse> offers = row.offers().stream()
                .map(offer -> mapper.toPrice(offer.product(), senderNames.get(offer.product().getSenderId()),
                        offer.price(), offer.pieces())).toList();
        Article article = own == null ? null : new Article(own.itm8(), own.name(), own.stock(), own.weekly(),
                own.inStockDays(), own.salePrice(), margin(own.salePrice(), best.getVatRate(), lastPrice(own)));
        List<StoreView> friends = row.found().stream().filter(one -> !one.side().own())
                .map(one -> new StoreView(one.side().id(), one.side().number(), one.side().name(),
                        one.side().accessible(), one.item().itm8(), one.item().name(), one.item().stock(),
                        one.item().weekly(), one.item().inStockDays(), one.item().salePrice(),
                        margin(one.item().salePrice(), best.getVatRate(), lastPrice(one.item()))))
                .toList();
        OfferProduct categorized = row.offers().stream().map(Priced::product).filter(offer -> offer.getSubfamilyCode() != null)
                .findFirst().orElse(best);
        return new OfferItemResponse(row.key(), best.getName(), best.getEan(), best.getVatRate(), best.isDeposit(),
                categorized.getSubfamilyCode(), "AI".equals(categorized.getSubfamilySource()), offers, row.pieces(), article,
                row.cadencier(), row.basePrice(), row.baseDifference(), row.reference(), row.difference(),
                row.deal(limits.dealPercent()), row.suspicious(), row.margin(), row.potential(),
                lastPurchases(row.found()), friends, photo == null || photo.checked(),
                photo == null ? null : photo.url(), photo == null ? null : photo.thumbnailUrl(),
                photo == null ? null : photo.source());
    }
}
