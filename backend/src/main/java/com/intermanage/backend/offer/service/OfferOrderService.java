package com.intermanage.backend.offer.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.component.XlsxWriter;
import com.intermanage.backend.common.component.XlsxWriter.Cell;
import com.intermanage.backend.common.component.XlsxWriter.Column;
import com.intermanage.backend.common.component.XlsxWriter.Row;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.offer.dto.OfferCartLine;
import com.intermanage.backend.offer.dto.OfferCartRequest;
import com.intermanage.backend.offer.dto.OfferOrderResponse;
import com.intermanage.backend.offer.dto.OfferOrderSummary;
import com.intermanage.backend.offer.entity.OfferOrder;
import com.intermanage.backend.offer.entity.OfferOrderLine;
import com.intermanage.backend.offer.entity.OfferProduct;
import com.intermanage.backend.offer.entity.OfferSender;
import com.intermanage.backend.offer.mapper.SupplierOfferMapper;
import com.intermanage.backend.offer.repository.OfferOrderLineRepository;
import com.intermanage.backend.offer.repository.OfferOrderRepository;
import com.intermanage.backend.offer.repository.OfferProductRepository;
import com.intermanage.backend.offer.repository.OfferSenderRepository;
import com.intermanage.backend.offer.repository.OfferStoreRepository;
import com.intermanage.backend.offer.repository.OfferStoreRepository.Delivered;
import com.intermanage.backend.offer.repository.OfferStoreRepository.SoldSince;
import com.intermanage.backend.offer.repository.OfferStoreRepository.StoreArticle;
import com.intermanage.backend.pricecheck.service.PriceCheckService;
import com.intermanage.backend.sales.service.PeriodSummaryService.ExportFile;

/**
 * Koszyk i zamówienia u hurtowni. Koszyk żyje w przeglądarce (numery towarów i ilości), a ceny zawsze podaje serwer z
 * dzisiejszej oferty. Potwierdzone zamówienie zapisuje je na stałe i pokazuje potem, jak towar się sprzedał.
 */
@Service
public class OfferOrderService {

    private static final String XLSX = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss");
    private static final int HISTORY_LIMIT = 300;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    /** Dostawa przyjęta później niż tyle dni po zamówieniu to już inne zamówienie. */
    private static final int DELIVERY_DAYS = 30;

    private static final List<Column> COLUMNS = List.of(new Column("Lp.", 6), new Column("Nr hurtowni", 14),
            new Column("EAN", 16), new Column("Nazwa", 52), new Column("Ilość", 10), new Column("Jm", 8),
            new Column("W opakowaniu", 14), new Column("Opakowań", 11), new Column("Cena netto", 12),
            new Column("VAT %", 8), new Column("Wartość netto", 15));

    private final OfferProductRepository products;
    private final OfferSenderRepository senders;
    private final OfferOrderRepository orders;
    private final OfferOrderLineRepository lines;
    private final OfferStoreRepository storeData;
    private final AppUserRepository users;
    private final SupplierOfferMapper mapper;
    private final XlsxWriter xlsx;

    public OfferOrderService(OfferProductRepository products, OfferSenderRepository senders,
            OfferOrderRepository orders, OfferOrderLineRepository lines, OfferStoreRepository storeData,
            AppUserRepository users, SupplierOfferMapper mapper, XlsxWriter xlsx) {
        this.products = products;
        this.senders = senders;
        this.orders = orders;
        this.lines = lines;
        this.storeData = storeData;
        this.users = users;
        this.mapper = mapper;
        this.xlsx = xlsx;
    }

    /** Dostawa i sprzedaż pozycji zamówienia. */
    public record LineSales(String itm8, BigDecimal stock, LocalDate deliveredOn, BigDecimal deliveredQuantity,
            BigDecimal soldQuantity, BigDecimal soldGross, BigDecimal soldMargin, BigDecimal soldPercent) {

        static final LineSales NONE = new LineSales(null, null, null, null, null, null, null, null);
    }

    private record Ordered(OfferProduct product, BigDecimal quantity) {
    }

    private record Sheet(String supplier, List<OfferOrderLine> lines) {
    }

    /** Pozycje koszyka z dzisiejszymi cenami; towar, którego nie ma już w ofercie, też wraca. */
    @Transactional(readOnly = true)
    public List<OfferCartLine> cart(OfferCartRequest request) {
        Map<UUID, OfferSender> byId = senderMap();
        return products.findAllById(ids(request)).stream().map(product -> {
            OfferSender sender = byId.get(product.getSenderId());
            return mapper.toCartLine(product, sender.getName(), available(product, sender));
        }).toList();
    }

    @Transactional(readOnly = true)
    public ExportFile cartXlsx(OfferCartRequest request) {
        Map<UUID, OfferSender> names = senderMap();
        List<Sheet> sheets = new ArrayList<>();
        ordered(request).forEach((sender, items) -> sheets.add(new Sheet(names.get(sender).getName(),
                orderLines(null, items))));
        return file(sheets);
    }

    /** Zamówienie złożone: osobne dla każdej hurtowni z koszyka. */
    @Transactional
    public List<OfferOrderSummary> confirm(UUID storeId, UUID userId, OfferCartRequest request) {
        Map<UUID, OfferSender> names = senderMap();
        String author = users.findById(userId).map(AppUser::getDisplayName).orElse(null);
        List<OfferOrderSummary> result = new ArrayList<>();
        ordered(request).forEach((sender, items) -> {
            BigDecimal net = BigDecimal.ZERO;
            BigDecimal gross = BigDecimal.ZERO;
            for (Ordered item : items) {
                BigDecimal value = value(item.product().getNetPrice(), item.quantity());
                net = net.add(value);
                gross = gross.add(gross(value, item.product().getVatRate()));
            }
            OfferOrder order = orders.save(new OfferOrder(storeId, sender, names.get(sender).getName(), userId,
                    items.size(), net, gross));
            lines.saveAll(orderLines(order.getId(), items));
            result.add(mapper.toOrder(order, author));
        });
        return result;
    }

    @Transactional(readOnly = true)
    public List<OfferOrderSummary> history(UUID storeId) {
        List<OfferOrder> found = orders.findByStoreIdAndDeletedAtIsNullOrderByOrderedAtDesc(storeId,
                Limit.of(HISTORY_LIMIT));
        Map<UUID, String> authors = users.findAllById(found.stream().map(OfferOrder::getOrderedBy)
                .filter(Objects::nonNull).distinct().toList()).stream()
                .collect(Collectors.toMap(AppUser::getId, AppUser::getDisplayName));
        return found.stream().map(order -> mapper.toOrder(order,
                order.getOrderedBy() == null ? null : authors.get(order.getOrderedBy()))).toList();
    }

    @Transactional(readOnly = true)
    public OfferOrderResponse order(UUID storeId, UUID orderId) {
        OfferOrder order = find(storeId, orderId);
        List<OfferOrderLine> rows = lines.findByOrderIdOrderByPosition(orderId);
        Map<Long, LineSales> sales = sales(storeId, order.getOrderedAt(), rows);
        String author = order.getOrderedBy() == null ? null
                : users.findById(order.getOrderedBy()).map(AppUser::getDisplayName).orElse(null);
        List<OfferOrderResponse.Line> result = rows.stream()
                .map(line -> mapper.toOrderLine(line, sales.getOrDefault(line.getId(), LineSales.NONE))).toList();
        return new OfferOrderResponse(mapper.toOrder(order, author), result,
                (int) result.stream().filter(line -> line.deliveredOn() != null).count(),
                sum(result, OfferOrderResponse.Line::soldGross), sum(result, OfferOrderResponse.Line::soldMargin));
    }

    @Transactional(readOnly = true)
    public ExportFile orderXlsx(UUID storeId, UUID orderId) {
        OfferOrder order = find(storeId, orderId);
        return file(List.of(new Sheet(order.getSenderName(), lines.findByOrderIdOrderByPosition(orderId))));
    }

    @Transactional
    public void delete(UUID storeId, UUID orderId, UUID userId) {
        find(storeId, orderId).delete(userId);
    }

    @Transactional
    public void restore(UUID storeId, UUID orderId) {
        orders.findByIdAndStoreId(orderId, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego zamówienia.")).restore();
    }

    private OfferOrder find(UUID storeId, UUID orderId) {
        return orders.findByIdAndStoreId(orderId, storeId).filter(order -> order.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego zamówienia."));
    }

    /** Sprzedaż od pierwszego przyjęcia towaru po zamówieniu; artykuł szukany dziś, bo nowy towar dostaje kod później. */
    private Map<Long, LineSales> sales(UUID storeId, Instant orderedAt, List<OfferOrderLine> rows) {
        Map<String, List<OfferOrderLine>> byKey = rows.stream().filter(line -> line.getEan() != null)
                .collect(Collectors.groupingBy(line -> line.getEan().replaceFirst("^0+", "")));
        String[] keys = byKey.keySet().stream().filter(OfferStoreDataService::shared).toArray(String[]::new);
        if (keys.length == 0) {
            return Map.of();
        }
        List<StoreArticle> articles = storeData.findArticles(storeId, keys, LocalDate.now(StoreTime.ZONE));
        if (articles.isEmpty()) {
            return Map.of();
        }
        LocalDate since = orderedAt.atZone(StoreTime.ZONE).toLocalDate();
        Map<String, Delivered> deliveries = new LinkedHashMap<>();
        storeData.findDeliveries(storeId, since.atStartOfDay(), since.plusDays(DELIVERY_DAYS + 1L).atStartOfDay(),
                articles.stream().map(StoreArticle::getItm8).distinct().toArray(String[]::new),
                PriceCheckService.BASE_SUPPLIER_CODES.toArray(String[]::new))
                .forEach(row -> deliveries.putIfAbsent(row.getItm8(), row));
        Map<String, SoldSince> sold = deliveries.isEmpty() ? Map.of()
                : storeData.findSoldSince(storeId, deliveries.keySet().toArray(String[]::new),
                        deliveries.values().stream().map(row -> row.getDay().toString()).toArray(String[]::new))
                        .stream().collect(Collectors.toMap(SoldSince::getItm8, Function.identity()));
        Map<Long, LineSales> result = new HashMap<>();
        for (StoreArticle article : articles) {
            LineSales one = lineSales(article, deliveries.get(article.getItm8()), sold.get(article.getItm8()));
            byKey.get(article.getKey()).forEach(line -> result.put(line.getId(), one));
        }
        return result;
    }

    private static LineSales lineSales(StoreArticle article, Delivered delivery, SoldSince sale) {
        if (delivery == null) {
            return new LineSales(article.getItm8(), article.getStock(), null, null, null, null, null, null);
        }
        BigDecimal quantity = sale == null ? BigDecimal.ZERO : sale.getQuantity();
        return new LineSales(article.getItm8(), article.getStock(), delivery.getDay(), delivery.getQuantity(),
                quantity, sale == null ? null : sale.getSaleGross(), sale == null ? null : sale.getMargin(),
                quantity.multiply(HUNDRED).divide(delivery.getQuantity(), 0, RoundingMode.HALF_UP).min(HUNDRED));
    }

    /** Pozycje po hurtowniach; towar, którego dziś nie ma w ofercie albo nie ma ceny, zatrzymuje zamówienie. */
    private Map<UUID, List<Ordered>> ordered(OfferCartRequest request) {
        Map<Long, OfferProduct> byId = products.findAllById(ids(request)).stream()
                .collect(Collectors.toMap(OfferProduct::getId, Function.identity()));
        Map<UUID, OfferSender> names = senderMap();
        Map<UUID, List<Ordered>> result = new LinkedHashMap<>();
        List<String> missing = new ArrayList<>();
        for (OfferCartRequest.Item item : request.items()) {
            OfferProduct product = byId.get(item.id());
            if (product == null) {
                throw ApiException.badRequest("W koszyku jest towar, którego nie ma w ofertach. Odśwież koszyk.");
            }
            if (available(product, names.get(product.getSenderId()))) {
                result.computeIfAbsent(product.getSenderId(), key -> new ArrayList<>())
                        .add(new Ordered(product, item.quantity()));
            } else {
                missing.add(product.getName());
            }
        }
        if (!missing.isEmpty()) {
            throw ApiException.conflict("Tych towarów nie ma już w ofercie, usuń je z koszyka: "
                    + String.join(", ", missing.subList(0, Math.min(3, missing.size())))
                    + (missing.size() > 3 ? " i " + (missing.size() - 3) + " kolejne" : "") + ".");
        }
        return result;
    }

    private static List<Long> ids(OfferCartRequest request) {
        return request.items().stream().map(OfferCartRequest.Item::id).distinct().toList();
    }

    private static List<OfferOrderLine> orderLines(UUID orderId, List<Ordered> items) {
        List<OfferOrderLine> rows = new ArrayList<>();
        items.forEach(item -> rows.add(new OfferOrderLine(orderId, rows.size() + 1, item.product(), item.quantity())));
        return rows;
    }

    private static boolean available(OfferProduct product, OfferSender sender) {
        return product.isActive() && product.getNetPrice() != null && sender != null && sender.getDeletedAt() == null;
    }

    /** Także hurtownie usunięte z listy: koszyk dalej zna ich nazwy. */
    private Map<UUID, OfferSender> senderMap() {
        return senders.findAll().stream().collect(Collectors.toMap(OfferSender::getId, Function.identity()));
    }

    /** Jedna hurtownia = jej plik; kilka = sekcje jedna pod drugą, każda z nagłówkiem i sumą. */
    private ExportFile file(List<Sheet> suppliers) {
        boolean single = suppliers.size() == 1;
        List<Row> rows = new ArrayList<>();
        for (Sheet supplier : suppliers) {
            if (!single) {
                if (!rows.isEmpty()) {
                    rows.add(Row.of());
                }
                rows.add(Row.of(Cell.bold(supplier.supplier())));
            }
            BigDecimal total = BigDecimal.ZERO;
            for (OfferOrderLine line : supplier.lines()) {
                BigDecimal value = value(line.getNetPrice(), line.getQuantity());
                total = total.add(value);
                boolean packed = line.getPackSize() != null && line.getPackSize().signum() > 0;
                rows.add(Row.of(line.getPosition(), line.getSupplierCode(), line.getEan(), line.getName(),
                        line.getQuantity(), line.getUnit(), packed ? line.getPackSize() : null,
                        packed ? line.getQuantity().divide(line.getPackSize(), 2, RoundingMode.HALF_UP) : null,
                        Cell.money(line.getNetPrice()), line.getVatRate(), Cell.money(value)));
            }
            rows.add(Row.of(Cell.bold("Razem"), null, null, null, null, null, null, null, null, null,
                    Cell.boldMoney(total)));
        }
        String title = single ? "Zamówienie: " + suppliers.getFirst().supplier()
                : "Zamówienie dla " + suppliers.size() + " hurtowni";
        String part = single ? ReportText.normalize(suppliers.getFirst().supplier()).replace(' ', '_') : "hurtownie";
        String fileName = "zamowienie_" + (part.length() > 40 ? part.substring(0, 40) : part) + "_"
                + LocalDateTime.now(StoreTime.ZONE).format(STAMP) + ".xlsx";
        return new ExportFile(fileName, XLSX, xlsx.writeRows("Zamówienie",
                List.of(Row.of(Cell.bold(title)), Row.of()), COLUMNS, rows));
    }

    private static BigDecimal value(BigDecimal price, BigDecimal quantity) {
        return price.multiply(quantity).setScale(2, RoundingMode.HALF_UP);
    }

    private static BigDecimal gross(BigDecimal net, BigDecimal vatRate) {
        return vatRate == null ? net
                : net.multiply(HUNDRED.add(vatRate)).divide(HUNDRED, 2, RoundingMode.HALF_UP);
    }

    private static BigDecimal sum(List<OfferOrderResponse.Line> rows,
            Function<OfferOrderResponse.Line, BigDecimal> value) {
        return rows.stream().map(value).filter(Objects::nonNull).reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
