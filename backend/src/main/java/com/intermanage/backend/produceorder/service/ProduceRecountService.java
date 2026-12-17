package com.intermanage.backend.produceorder.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.collector.dto.CollectorFileDtos;
import com.intermanage.backend.collector.service.CollectorFileService;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.PriceControlFile;
import com.intermanage.backend.produceorder.component.ProduceArticle;
import com.intermanage.backend.produceorder.component.StockCheck;
import com.intermanage.backend.produceorder.dto.ProduceRecountList;
import com.intermanage.backend.produceorder.dto.ProduceRecountRequest;
import com.intermanage.backend.produceorder.entity.ProduceKind;
import com.intermanage.backend.produceorder.entity.ProduceKindName;
import com.intermanage.backend.produceorder.entity.ProduceRecount;
import com.intermanage.backend.produceorder.mapper.ProduceRecountMapper;
import com.intermanage.backend.produceorder.repository.ProduceKindNameRepository;
import com.intermanage.backend.produceorder.repository.ProduceRecountRepository;
import com.intermanage.backend.produceorder.repository.ProduceSalesRepository;
import com.intermanage.backend.produceorder.repository.ProduceStockRepository;

/**
 * Lista „Do przeliczenia”: artykuły warzyw i owoców, których stan w kartotece wygląda na błędny ({@link StockCheck}),
 * od największej kwoty. Policzone ilości zbierają się w jednej inwentaryzacji czekającej na wgranie w Kolektory →
 * Inwentaryzacje. Tylko artykuły z rodzajem w kalendarzu sezonowości (orzechy i bakalie z tej samej rodziny
 * nomenklatury odpadają).
 */
@Service
public class ProduceRecountService {

    /** Przeliczony artykuł nie wraca na listę przez tyle dni, zanim kartoteka pokaże poprawiony stan. */
    static final int PAUSE_DAYS = 3;
    static final int MAX_ITEMS = 50;

    private final ProduceSalesRepository sales;
    private final ProduceStockRepository stock;
    private final ProduceRecountRepository recounts;
    private final ProduceKindNameRepository names;
    private final CollectorFileService collectorFiles;
    private final ProduceRecountMapper mapper;
    private final AppUserRepository users;

    public ProduceRecountService(ProduceSalesRepository sales, ProduceStockRepository stock,
            ProduceRecountRepository recounts, ProduceKindNameRepository names, CollectorFileService collectorFiles,
            ProduceRecountMapper mapper, AppUserRepository users) {
        this.sales = sales;
        this.stock = stock;
        this.recounts = recounts;
        this.names = names;
        this.collectorFiles = collectorFiles;
        this.mapper = mapper;
        this.users = users;
    }

    private record Candidate(ProduceSalesRepository.Article row, ProduceArticle article, ProduceKind kind) {
    }

    @Transactional(readOnly = true)
    public ProduceRecountList list(UUID storeId) {
        List<ProduceRecount> recent = recounts.findSince(storeId, Instant.now().minus(PAUSE_DAYS, ChronoUnit.DAYS));
        Set<UUID> loaded = collectorFiles.loaded(recent.stream().map(ProduceRecount::getCollectorFileId)
                .filter(Objects::nonNull).collect(Collectors.toSet()));
        List<ProduceRecountList.Counted> counted = recent.stream()
                .map(recount -> mapper.toCounted(recount, loaded.contains(recount.getCollectorFileId()))).toList();
        CollectorFileDtos.Response open = collectorFiles.openRecount(storeId);
        ProduceRecountList.Waiting waiting = open == null ? null
                : new ProduceRecountList.Waiting(open.id(), open.createdAt(), open.lineCount());
        LocalDateTime stockDate = sales.findStockDate(storeId).orElse(null);
        LocalDate salesDate = sales.findLastSaleDate(storeId).orElse(null);
        if (stockDate == null || salesDate == null) {
            return new ProduceRecountList(stockDate, salesDate, false, PAUSE_DAYS, waiting, List.of(), counted);
        }
        LocalDate stockDay = stockDate.toLocalDate();
        Set<String> paused = recent.stream().map(ProduceRecount::getItm8).collect(Collectors.toSet());
        LocalDate salesFrom = salesDate.minusDays(StockCheck.SALES_DAYS - 1L);
        Map<String, List<Candidate>> groups = new HashMap<>();
        Map<String, ProduceKind> kindOfName = kinds();
        for (ProduceSalesRepository.Article row : sales.findArticles(storeId, salesFrom)) {
            ProduceKind kind = kindOfName.get(ProduceCalendarService.key(row.getName()));
            if (kind != null) {
                String ean = stripZeros(row.getEan());
                groups.computeIfAbsent(kind.getId() + (ean.isEmpty() ? "/i" + row.getItm8() : "/e" + ean),
                        any -> new ArrayList<>()).add(new Candidate(row, ProduceArticle.of(row), kind));
            }
        }
        if (groups.isEmpty()) {
            return new ProduceRecountList(stockDate, salesDate, false, PAUSE_DAYS, waiting, List.of(), counted);
        }
        String[] allItm8s = groups.values().stream().flatMap(List::stream).map(member -> member.row().getItm8())
                .toArray(String[]::new);
        Map<String, double[]> ownDaily = new HashMap<>();
        Map<String, double[]> ownCosts = new HashMap<>();
        for (ProduceStockRepository.DaySale sale : stock.findDaySales(storeId, allItm8s, salesFrom, salesDate)) {
            int day = (int) ChronoUnit.DAYS.between(salesFrom, sale.getSaleDate());
            ownDaily.computeIfAbsent(sale.getItm8(), itm8 -> new double[StockCheck.SALES_DAYS])[day] +=
                    sale.getQuantity().doubleValue();
            double[] cost = ownCosts.computeIfAbsent(sale.getItm8(), itm8 -> new double[2]);
            cost[0] += sale.getQuantity().doubleValue();
            cost[1] += sale.getCost() == null ? 0 : sale.getCost().doubleValue();
        }

        // Ten sam EAN w rodzaju to jeden towar pod nowym kodem (np. lokalny ITM8 zamiast centralnego): stan liczy się na
        // aktywnym, ostatnio sprzedawanym, a sprzedaż i dostawy starego kodu są jego historią.
        Map<String, Candidate> candidates = new HashMap<>();
        Map<String, String> mainOf = new HashMap<>();
        Map<String, double[]> daily = new HashMap<>();
        Map<String, double[]> costs = new HashMap<>();
        for (List<Candidate> group : groups.values()) {
            Candidate main = group.stream().min(Comparator.comparing((Candidate member) -> member.row().getActive()
                    != null && member.row().getActive()).reversed()
                    .thenComparing(member -> lastSaleDay(ownDaily.get(member.row().getItm8())), Comparator.reverseOrder())
                    .thenComparing(member -> member.row().getItm8())).orElseThrow();
            String itm8 = main.row().getItm8();
            for (Candidate member : group) {
                mainOf.put(member.row().getItm8(), itm8);
                add(daily, itm8, ownDaily.get(member.row().getItm8()), StockCheck.SALES_DAYS);
                add(costs, itm8, ownCosts.get(member.row().getItm8()), 2);
            }
            if (main.row().getStock() != null && !paused.contains(itm8)) {
                candidates.put(itm8, main);
            }
        }
        if (candidates.isEmpty()) {
            return new ProduceRecountList(stockDate, salesDate, false, PAUSE_DAYS, waiting, List.of(), counted);
        }

        boolean deliveriesKnown = stock.findLastReceiptDate(storeId)
                .map(day -> !day.isBefore(stockDay.minusDays(1))).orElse(false);
        Map<String, Map<LocalDate, Double>> received = new HashMap<>();
        Map<String, double[]> receivedCosts = new HashMap<>();
        if (deliveriesKnown) {
            receipts(storeId, candidates, mainOf, stockDay, received, receivedCosts);
        }

        List<ProduceRecountList.Item> items = new ArrayList<>();
        for (Candidate candidate : candidates.values()) {
            String itm8 = candidate.row().getItm8();
            int shelfDays = StockCheck.shelfDays(candidate.kind().getShelfLifeDays());
            Double receivedQuantity = null;
            if (deliveriesKnown) {
                LocalDate from = stockDay.minusDays(shelfDays - 1L);
                receivedQuantity = received.getOrDefault(itm8, Map.of()).entrySet().stream()
                        .filter(entry -> !entry.getKey().isBefore(from) && !entry.getKey().isAfter(stockDay))
                        .mapToDouble(Map.Entry::getValue).sum();
            }
            Double unitCost = unitCost(costs.get(itm8));
            if (unitCost == null) {
                unitCost = unitCost(receivedCosts.get(itm8));
            }
            double[] days = daily.getOrDefault(itm8, new double[StockCheck.SALES_DAYS]);
            StockCheck.Finding finding = StockCheck.check(new StockCheck.Input(
                    candidate.row().getStock().doubleValue(), days, receivedQuantity, shelfDays, unitCost));
            if (finding == null) {
                continue;
            }
            LocalDate lastSale = null;
            for (int day = days.length - 1; day >= 0 && lastSale == null; day--) {
                lastSale = days[day] > 0 ? salesFrom.plusDays(day) : null;
            }
            items.add(new ProduceRecountList.Item(itm8, candidate.row().getEan(), candidate.row().getName(),
                    candidate.row().getBrand(), candidate.kind().getName(), candidate.article().weighed(),
                    candidate.row().getStock(), finding.reason(), scaled(finding.suspect(), 3),
                    unitCost == null ? null : scaled(finding.value(), 2), scaled(finding.average(), 3),
                    finding.idleDays(), lastSale, receivedQuantity == null ? null : scaled(receivedQuantity, 3),
                    shelfDays));
        }
        items.sort(Comparator.comparing((ProduceRecountList.Item item) -> item.value() == null ? BigDecimal.ZERO
                : item.value()).reversed().thenComparing(ProduceRecountList.Item::name));
        return new ProduceRecountList(stockDate, salesDate, deliveriesKnown, PAUSE_DAYS, waiting,
                items.size() > MAX_ITEMS ? items.subList(0, MAX_ITEMS) : items, counted);
    }

    /**
     * Przeliczenie: artykuł dopisuje się do czekającej inwentaryzacji w Kolektory → Inwentaryzacje (kilka przeliczeń
     * idzie jednym plikiem, gdy ktoś ją wgra) i zostaje wpis w historii. Pomyłkę poprawia kolejne przeliczenie: w
     * czekającej inwentaryzacji podmienia ilość.
     */
    @Transactional
    public ProduceRecountList.Counted count(UUID storeId, ProduceRecountRequest request, UUID actorId) {
        LocalDate today = LocalDate.now(StoreTime.ZONE);
        ProduceSalesRepository.Article row = sales.findArticles(storeId, today.minusDays(StockCheck.SALES_DAYS))
                .stream().filter(found -> found.getItm8().equals(request.itm8())).findFirst()
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego artykułu warzyw w kartotece sklepu"));
        ProduceArticle article = ProduceArticle.of(row);
        BigDecimal quantity = request.quantity().stripTrailingZeros();
        if (!article.weighed() && quantity.scale() > 0) {
            throw ApiException.badRequest("Ten artykuł liczy się w sztukach, bez części po przecinku");
        }
        String ean = PriceControlFile.ean(row.getEan());
        if (ean == null) {
            throw ApiException.badRequest("Artykuł nie ma EAN-u, więc stan trzeba poprawić w programie sklepu");
        }
        LocalDate salesDate = sales.findLastSaleDate(storeId).orElse(today);
        double[] cost = new double[2];
        for (ProduceStockRepository.DaySale sale : stock.findDaySales(storeId, new String[] {row.getItm8()},
                salesDate.minusDays(StockCheck.SALES_DAYS - 1L), salesDate)) {
            cost[0] += sale.getQuantity().doubleValue();
            cost[1] += sale.getCost() == null ? 0 : sale.getCost().doubleValue();
        }
        Double unitCost = unitCost(cost);
        UUID file = collectorFiles.addToRecount(storeId,
                new CollectorFileDtos.Item(row.getItm8(), ean, row.getName(), row.getBrand(), quantity), actorId);
        ProduceRecount saved = recounts.saveAndFlush(new ProduceRecount(storeId, row.getItm8(), ean, row.getName(),
                article.weighed(), request.reason(), row.getStock() == null ? BigDecimal.ZERO : row.getStock(),
                quantity, unitCost == null ? null : BigDecimal.valueOf(unitCost).setScale(4, RoundingMode.HALF_UP),
                file, users.getReferenceById(actorId)));
        return mapper.toCounted(saved, false);
    }

    private Map<String, ProduceKind> kinds() {
        Map<String, ProduceKind> kindOfName = new HashMap<>();
        for (ProduceKindName name : names.findAllWithKind()) {
            if (name.getKind() != null && name.getKind().getDeletedAt() == null) {
                kindOfName.put(name.getNameKey(), name.getKind());
            }
        }
        return kindOfName;
    }

    /**
     * Przyjęcia z ostatnich {@link StockCheck#MAX_SHELF_DAYS} dni dzień po dniu. Linia ma ITM8 dostawcy, więc artykuł
     * sklepu to ten sam ITM8 (także dawny kod z tym samym EAN-em, {@code mainOf}), któryś jego EAN albo ta sama nazwa
     * (tylko gdy jednoznaczna).
     */
    private void receipts(UUID storeId, Map<String, Candidate> candidates, Map<String, String> mainOf,
            LocalDate stockDay, Map<String, Map<LocalDate, Double>> received, Map<String, double[]> receivedCosts) {
        String[] itm8s = mainOf.keySet().toArray(String[]::new);
        Map<String, String> byEan = new HashMap<>();
        Map<String, String> byName = new HashMap<>();
        Set<String> ambiguous = new HashSet<>();
        for (Candidate candidate : candidates.values()) {
            String itm8 = candidate.row().getItm8();
            byEan.putIfAbsent(stripZeros(candidate.row().getEan()), itm8);
            String name = ProduceCalendarService.key(candidate.row().getName());
            if (byName.putIfAbsent(name, itm8) != null) {
                ambiguous.add(name);
            }
        }
        for (ProduceStockRepository.ArticleEan extra : stock.findEans(storeId, itm8s)) {
            String main = mainOf.get(extra.getItm8());
            if (candidates.containsKey(main)) {
                byEan.putIfAbsent(stripZeros(extra.getEan()), main);
            }
        }
        byEan.remove("");
        ambiguous.forEach(byName::remove);
        for (ProduceStockRepository.Receipt line : stock.findReceipts(storeId, itm8s,
                byEan.keySet().toArray(String[]::new), stockDay.minusDays(StockCheck.MAX_SHELF_DAYS - 1L), stockDay)) {
            String main = mainOf.get(line.getItm8());
            if (main != null && !candidates.containsKey(main)) {
                continue;
            }
            String itm8 = main != null ? main : byEan.get(stripZeros(line.getEan()));
            if (itm8 == null) {
                itm8 = byName.get(ProduceCalendarService.key(line.getName()));
            }
            if (itm8 == null || line.getQuantity() == null) {
                continue;
            }
            received.computeIfAbsent(itm8, key -> new HashMap<>()).merge(line.getDay(),
                    line.getQuantity().doubleValue(), Double::sum);
            double[] cost = receivedCosts.computeIfAbsent(itm8, key -> new double[2]);
            cost[0] += line.getQuantity().doubleValue();
            cost[1] += line.getValue().doubleValue();
        }
    }

    /** Numer ostatniego dnia ze sprzedażą, -1 bez sprzedaży. */
    private static int lastSaleDay(double[] days) {
        for (int day = days == null ? -1 : days.length - 1; day >= 0; day--) {
            if (days[day] > 0) {
                return day;
            }
        }
        return -1;
    }

    private static void add(Map<String, double[]> sums, String itm8, double[] values, int length) {
        if (values != null) {
            double[] sum = sums.computeIfAbsent(itm8, key -> new double[length]);
            for (int i = 0; i < length; i++) {
                sum[i] += values[i];
            }
        }
    }

    /** Koszt jednostki z sumy ilości i wartości; {@code null} bez ilości. */
    private static Double unitCost(double[] sums) {
        return sums == null || sums[0] <= 0 || sums[1] <= 0 ? null : sums[1] / sums[0];
    }

    private static BigDecimal scaled(double value, int scale) {
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP);
    }

    private static String stripZeros(String code) {
        return code == null ? "" : code.strip().replaceFirst("^0+", "");
    }
}
