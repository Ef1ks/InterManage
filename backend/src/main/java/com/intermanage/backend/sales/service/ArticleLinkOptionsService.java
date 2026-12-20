package com.intermanage.backend.sales.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.common.component.HeavyQueries;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.product.dto.ArticleLinks;
import com.intermanage.backend.product.entity.ArticleStoreLink;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.service.ArticleStoreLinkService;
import com.intermanage.backend.sales.component.JoinedSales;
import com.intermanage.backend.sales.dto.ArticleLinkOptions;
import com.intermanage.backend.sales.dto.ArticleLinkOptions.Item;
import com.intermanage.backend.sales.dto.ArticleLinkOptions.Target;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.sales.repository.SaleRepository.ArticleSales;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Z czym artykuł raportu kilku sklepów jest połączony i z czym można go połączyć: wspólne okno sprzedaży za okres,
 * porównania sprzedaży ze sklepem i topów. Same połączenia zapisuje {@link ArticleStoreLinkService}.
 */
@Service
public class ArticleLinkOptionsService {

    private static final int REGION_LENGTH = 2;

    private final SaleRepository sales;
    private final ProductRepository products;
    private final NomenclatureRepository nomenclatures;
    private final StoreRepository stores;
    private final CounterReportService counterReports;
    private final ArticleStoreLinkService articleLinks;
    private final HeavyQueries heavy;
    private final TransactionTemplate readOnly;

    public ArticleLinkOptionsService(SaleRepository sales, ProductRepository products,
            NomenclatureRepository nomenclatures, StoreRepository stores, CounterReportService counterReports,
            ArticleStoreLinkService articleLinks, HeavyQueries heavy, PlatformTransactionManager transactions) {
        this.heavy = heavy;
        this.readOnly = new TransactionTemplate(transactions);
        this.readOnly.setReadOnly(true);
        this.sales = sales;
        this.products = products;
        this.nomenclatures = nomenclatures;
        this.stores = stores;
        this.counterReports = counterReports;
        this.articleLinks = articleLinks;
    }

    /**
     * {@code source}: sklep artykułu {@code itm8}, {@code reportStores}: sklepy raportu (bieżący może być wśród
     * nich). Każdy musi być bieżącym, dostępnym użytkownikowi albo zaprzyjaźnionym, inaczej 403.
     */
    @Transactional(readOnly = true)
    public ArticleLinkOptions options(UUID storeId, UUID userId, UUID source, String itm8, List<UUID> reportStores,
            LocalDate from, LocalDate to) {
        ReportPeriod.check(from, to, PeriodSalesService.MAX_DAYS);
        if (!itm8.matches("\\d{1,13}")) {
            throw ApiException.badRequest("ITM8 to do 13 cyfr");
        }
        String code = "0".repeat(13 - itm8.length()) + itm8;
        Set<UUID> ids = new LinkedHashSet<>();
        ids.add(source);
        ids.addAll(reportStores);
        if (ids.size() > PeriodSalesService.MAX_JOINED_STORES) {
            throw ApiException.badRequest("Najwyżej " + PeriodSalesService.MAX_JOINED_STORES + " sklepów naraz");
        }
        Set<UUID> allowed = counterReports.options(storeId, userId).stream().map(option -> option.id())
                .collect(Collectors.toSet());
        if (ids.stream().anyMatch(id -> !id.equals(storeId) && !allowed.contains(id))) {
            throw ApiException.forbidden("Połączyć można tylko artykuły swoich sklepów i sklepów zaprzyjaźnionych");
        }

        Map<UUID, Store> byId = stores.findAllById(ids).stream()
                .collect(Collectors.toMap(Store::getId, Function.identity()));
        List<UUID> order = List.copyOf(ids);
        List<ArticleStoreLink> active = articleLinks.activeBetween(order);
        ArticleLinks links = ArticleLinks.of(active, order);
        Item item = item(source, code);
        String region = region(item.nomenclature());
        // Sprzedaż sklepów bez połączenia (i sklepu artykułu) równolegle, każda we własnej transakcji i w limicie
        // ciężkich zapytań: po kolei w jednej transakcji okno za 90 dni czekało kilka sekund na sklep.
        List<UUID> unlinked = order.subList(1, order.size()).stream()
                .filter(id -> links.counterpart(source, code, id) == null).toList();
        Map<UUID, List<ArticleSales>> sums = sums(unlinked.isEmpty() ? List.of() : order.stream()
                .filter(id -> id.equals(source) || unlinked.contains(id)).toList(), from, to);
        // Krajowe kody sprzedane w sklepie artykułu mają już tam swoją parę, więc nie są kandydatami.
        Set<String> sold = sums.getOrDefault(source, List.of()).stream().map(ArticleSales::getItm8)
                .collect(Collectors.toSet());
        List<Target> targets = new ArrayList<>();
        for (UUID id : order.subList(1, order.size())) {
            ArticleLinkOptions.Store store = store(byId.get(id));
            String linked = links.counterpart(source, code, id);
            if (linked != null) {
                targets.add(new Target(store, item(id, linked), linkId(active, links, source, code, id, linked), null,
                        List.of()));
                continue;
            }
            List<ArticleSales> theirs = sums.get(id);
            if (!JoinedSales.isLocal(code) && theirs.stream().anyMatch(article -> article.getItm8().equals(code))) {
                targets.add(new Target(store, null, null, item(id, code), List.of()));
                continue;
            }
            targets.add(new Target(store, null, null, null, candidates(id, theirs, region, sold, links, source)));
        }
        return new ArticleLinkOptions(store(byId.get(source)), item, targets);
    }

    private Map<UUID, List<ArticleSales>> sums(List<UUID> storeIds, LocalDate from, LocalDate to) {
        Map<UUID, List<ArticleSales>> result = new HashMap<>();
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            Map<UUID, Future<List<ArticleSales>>> futures = new HashMap<>();
            for (UUID id : storeIds) {
                futures.put(id, pool.submit(() -> heavy.run(() -> readOnly.execute(status -> {
                    sales.tuneForReport();
                    return List.copyOf(sales.sumArticles(id, from, to));
                }))));
            }
            for (Map.Entry<UUID, Future<List<ArticleSales>>> entry : futures.entrySet()) {
                result.put(entry.getKey(), entry.getValue().get());
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(e);
        } catch (ExecutionException e) {
            throw e.getCause() instanceof RuntimeException runtime ? runtime : new IllegalStateException(e);
        }
        return result;
    }

    /**
     * Sprzedane w okresie artykuły tego samego rejonu i lokalne kody z całego sklepu (te same towary na wagę sklepy
     * mają czasem w innym rejonie), bez artykułów, które mają już odpowiednik w sklepie łączonego artykułu.
     */
    private List<Item> candidates(UUID store, List<ArticleSales> theirs, String region, Set<String> sold,
            ArticleLinks links, UUID source) {
        Map<String, String> names = names(store);
        return theirs.stream()
                .filter(article -> region == null || region.equals(region(article.getSubfamilyCode()))
                        || JoinedSales.isLocal(article.getItm8()))
                .filter(article -> links.counterpart(store, article.getItm8(), source) == null)
                .filter(article -> JoinedSales.isLocal(article.getItm8()) || !sold.contains(article.getItm8()))
                .sorted(Comparator.comparing(ArticleSales::getSaleValueGross).reversed()
                        .thenComparing(ArticleSales::getItm8))
                .map(article -> new Item(article.getItm8(), article.getName(), article.getBrand(),
                        article.getSubfamilyCode(), names.get(article.getSubfamilyCode())))
                .toList();
    }

    /** Połączenie wprost z artykułem, a w łańcuchu (A z B, B z C) to, które dołącza artykuł tego sklepu. */
    private static UUID linkId(List<ArticleStoreLink> active, ArticleLinks links, UUID source, String itm8,
            UUID store, String linked) {
        return active.stream()
                .filter(link -> connects(link, source, itm8, store, linked)
                        || connects(link, store, linked, source, itm8))
                .map(ArticleStoreLink::getId).findFirst().orElseGet(() -> links.linkId(store, linked));
    }

    private static boolean connects(ArticleStoreLink link, UUID store, String itm8, UUID other, String otherItm8) {
        return link.getStoreId().equals(store) && link.getItm8().equals(itm8)
                && link.getLinkedStoreId().equals(other) && link.getLinkedItm8().equals(otherItm8);
    }

    private Item item(UUID store, String itm8) {
        Product product = products.findByStoreIdAndItm8In(store, List.of(itm8)).stream().findFirst().orElse(null);
        if (product == null) {
            return new Item(itm8, null, null, null, null);
        }
        String subfamily = product.getSubfamilyCode();
        return new Item(itm8, product.getName(), product.getBrand(), subfamily, names(store).get(subfamily));
    }

    private Map<String, String> names(UUID store) {
        Map<String, String> names = new HashMap<>();
        nomenclatures.findAllByStore(store)
                .forEach(item -> names.put(item.getCode(), item.getName().replaceFirst("^\\d+_", "").strip()));
        return names;
    }

    private static String region(String subfamily) {
        return subfamily == null || subfamily.length() < REGION_LENGTH ? null : subfamily.substring(0, REGION_LENGTH);
    }

    private static ArticleLinkOptions.Store store(Store store) {
        return new ArticleLinkOptions.Store(store.getId(), store.getNumber(), store.getName());
    }
}
