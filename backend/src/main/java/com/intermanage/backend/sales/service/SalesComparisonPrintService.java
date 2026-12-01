package com.intermanage.backend.sales.service;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.nomenclature.dto.NomenclatureOption;
import com.intermanage.backend.promotion.service.PromotionReportService;
import com.intermanage.backend.sales.component.SalesComparisonPdf;
import com.intermanage.backend.sales.component.SalesComparisonPdf.PrintRow;
import com.intermanage.backend.sales.component.SalesComparisonPdf.RowKind;
import com.intermanage.backend.sales.component.SalesComparisonPdf.Sheet;
import com.intermanage.backend.sales.component.SalesComparisonPdf.SummaryRow;
import com.intermanage.backend.sales.dto.ComparisonChange;
import com.intermanage.backend.sales.dto.PeriodSalesDepth;
import com.intermanage.backend.sales.dto.SalesComparisonPrintRequest;
import com.intermanage.backend.sales.dto.SalesFigures;
import com.intermanage.backend.sales.dto.SalesScope;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.sales.service.PeriodSummaryService.ExportFile;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Wydruk porównania sprzedaży: całe drzewo z jednego zapytania po artykułach (z filtrem nomenklatury i zmiany),
 * podzielone na sprzedaż w promocji i bez niej tak jak na ekranie, wiersze do wybranego poziomu i pozycje rozwinięte
 * ponad niego. Na górze podsumowanie: całość, w promocji, bez promocji.
 */
@Service
public class SalesComparisonPrintService {

    /** Najwięcej artykułów na wydruku (cały sklep do artykułów to setki stron). */
    static final int MAX_ARTICLES = 15_000;
    /** Klucz sprzedaży bez nomenklatury w {@code expanded}, jak w adresie raportu. */
    static final String UNASSIGNED = "brak";

    private final SaleRepository sales;
    private final SalesReportService reports;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final SalesComparisonPdf pdf;

    public SalesComparisonPrintService(SaleRepository sales, SalesReportService reports, StoreRepository stores,
            AppUserRepository users, SalesComparisonPdf pdf) {
        this.sales = sales;
        this.reports = reports;
        this.stores = stores;
        this.users = users;
        this.pdf = pdf;
    }

    private record Article(String itm8, String name, String ean, String brand, String subfamily,
            SalesFigures previous, SalesFigures current) {
    }

    @Transactional(readOnly = true)
    public ExportFile pdf(UUID storeId, SalesComparisonPrintRequest request, UUID userId) {
        ReportPeriod.check(request.previousFrom(), request.previousTo(), ReportPeriod.MAX_DAYS, "Poprzedni okres");
        ReportPeriod.check(request.currentFrom(), request.currentTo(), ReportPeriod.MAX_DAYS, "Aktualny okres");
        String[] codes = SalesReportService.filterCodes(request.nomenclatures());
        ComparisonChange change = request.change() == null ? ComparisonChange.ALL : request.change();
        SalesScope scope = request.scope() == null ? SalesScope.ALL : request.scope();
        PeriodSalesDepth depth = request.depth() == null ? PeriodSalesDepth.REGION : request.depth();
        Set<String> expanded = request.expanded() == null ? Set.of()
                : request.expanded().stream().map(String::strip).collect(Collectors.toSet());

        sales.tuneForReport();
        List<Article> all = sales.compareAllArticles(storeId, request.previousFrom(), request.previousTo(),
                request.currentFrom(), request.currentTo(), codes, change.name()).stream()
                .map(row -> new Article(row.getCode(), row.getName(), row.getEan(), row.getBrand(),
                        row.getSubfamilyCode(), figures(row, true), figures(row, false)))
                .toList();
        if (all.isEmpty()) {
            throw ApiException.badRequest("Brak sprzedaży do wydruku");
        }

        sales.avoidMergeJoin();
        LocalDate from = min(request.previousFrom(), request.currentFrom());
        LocalDate to = max(request.previousTo(), request.currentTo());
        Map<String, SalesFigures> promoPrevious = new HashMap<>();
        Map<String, SalesFigures> promoCurrent = new HashMap<>();
        for (SaleRepository.PromotionArticle row : sales.sumPromotionArticles(storeId, request.previousFrom(),
                request.previousTo(), request.currentFrom(), request.currentTo(), from, to,
                PromotionReportService.PRICE_FACTOR, PromotionReportService.MIN_REFERENCE_DAYS, codes)) {
            SalesFigures figures = new SalesFigures(row.getQuantity(), row.getCostValue(), row.getSaleValueGross(),
                    row.getSaleValueNet(), row.getMarginValue());
            ("c".equals(row.getPeriod()) ? promoCurrent : promoPrevious).merge(row.getItm8(), figures,
                    SalesFigures::plus);
        }

        // Podsumowanie liczy promocje tylko artykułów z wydruku (filtr zmiany zawęża artykuły).
        SalesFigures totalPrevious = SalesFigures.ZERO;
        SalesFigures totalCurrent = SalesFigures.ZERO;
        SalesFigures promoTotalPrevious = SalesFigures.ZERO;
        SalesFigures promoTotalCurrent = SalesFigures.ZERO;
        List<Article> scoped = new ArrayList<>();
        for (Article article : all) {
            SalesFigures inPromoPrevious = promoPrevious.getOrDefault(article.itm8(), SalesFigures.ZERO);
            SalesFigures inPromoCurrent = promoCurrent.getOrDefault(article.itm8(), SalesFigures.ZERO);
            totalPrevious = totalPrevious.plus(article.previous());
            totalCurrent = totalCurrent.plus(article.current());
            promoTotalPrevious = promoTotalPrevious.plus(inPromoPrevious);
            promoTotalCurrent = promoTotalCurrent.plus(inPromoCurrent);
            SalesFigures previous = switch (scope) {
                case ALL -> article.previous();
                case PROMOTION -> inPromoPrevious;
                case REGULAR -> article.previous().minus(inPromoPrevious);
            };
            SalesFigures current = switch (scope) {
                case ALL -> article.current();
                case PROMOTION -> inPromoCurrent;
                case REGULAR -> article.current().minus(inPromoCurrent);
            };
            if (!isZero(previous) || !isZero(current)) {
                scoped.add(new Article(article.itm8(), article.name(), article.ean(), article.brand(),
                        article.subfamily(), previous, current));
            }
        }
        List<SummaryRow> summary = List.of(
                new SummaryRow("Całość", totalPrevious, totalCurrent),
                new SummaryRow("W promocji", promoTotalPrevious, promoTotalCurrent),
                new SummaryRow("Bez promocji", totalPrevious.minus(promoTotalPrevious),
                        totalCurrent.minus(promoTotalCurrent)));

        Map<String, String> names = reports.nomenclatures(storeId).stream()
                .collect(Collectors.toMap(NomenclatureOption::code, option -> option.name() == null ? ""
                        : option.name(), (a, b) -> a));
        List<PrintRow> rows = tree(scoped, depth, expanded, names);
        long articleRows = rows.stream().filter(row -> row.kind() == RowKind.ARTICLE).count();
        if (articleRows > MAX_ARTICLES) {
            throw ApiException.badRequest("Wydruk miałby " + articleRows + " artykułów, najwięcej " + MAX_ARTICLES
                    + ". Wybierz mniej nomenklatur albo mniejsze rozwinięcie.");
        }
        SalesFigures rowsPrevious = scoped.stream().map(Article::previous).reduce(SalesFigures.ZERO,
                SalesFigures::plus);
        SalesFigures rowsCurrent = scoped.stream().map(Article::current).reduce(SalesFigures.ZERO,
                SalesFigures::plus);

        Store store = stores.findById(storeId).orElseThrow();
        String printedBy = userId != null ? users.findById(userId).map(AppUser::getDisplayName).orElse(null) : null;
        List<String> notes = new ArrayList<>();
        notes.add(depthLabel(depth) + (expanded.isEmpty() ? "" : ", wybrane pozycje rozwinięte dalej"));
        if (codes.length > 0) {
            notes.add("Nomenklatura: " + java.util.Arrays.stream(codes)
                    .map(code -> code + (names.containsKey(code) && !names.get(code).isEmpty()
                            ? " " + names.get(code) : ""))
                    .collect(Collectors.joining(", ")));
        }
        if (change != ComparisonChange.ALL) {
            notes.add(change == ComparisonChange.DECLINE ? "Tylko artykuły ze spadkiem" : "Tylko artykuły ze wzrostem");
        }
        String label = request.previousLabel() == null || request.previousLabel().isBlank() ? "Porównanie"
                : request.previousLabel().strip();
        byte[] content = pdf.pdf(new Sheet(store.getNumber(), store.getName(), request.previousFrom(),
                request.previousTo(), request.currentFrom(), request.currentTo(), label, scope, request.gross(),
                notes, summary, rows, rowsPrevious, rowsCurrent, printedBy));
        return new ExportFile("porownanie-sprzedazy-" + store.getNumber() + "-" + request.currentFrom() + "-"
                + request.currentTo() + ".pdf", "application/pdf", content);
    }

    /** Wiersze wydruku: rejony po kodzie (bez nomenklatury na końcu), pod nimi rozwinięte poziomy i artykuły. */
    private static List<PrintRow> tree(List<Article> articles, PeriodSalesDepth depth, Set<String> expanded,
            Map<String, String> names) {
        Map<String, List<Article>> bySubfamily = new HashMap<>();
        List<Article> unassigned = new ArrayList<>();
        for (Article article : articles) {
            if (article.subfamily() == null || article.subfamily().length() < 6) {
                unassigned.add(article);
            } else {
                bySubfamily.computeIfAbsent(article.subfamily(), key -> new ArrayList<>()).add(article);
            }
        }
        Map<String, Map<String, List<String>>> regions = new TreeMap<>();
        for (String subfamily : bySubfamily.keySet()) {
            regions.computeIfAbsent(subfamily.substring(0, 2), key -> new TreeMap<>())
                    .computeIfAbsent(subfamily.substring(0, 4), key -> new ArrayList<>()).add(subfamily);
        }
        List<PrintRow> rows = new ArrayList<>();
        for (var region : regions.entrySet()) {
            List<Article> inRegion = region.getValue().values().stream().flatMap(List::stream)
                    .flatMap(code -> bySubfamily.get(code).stream()).toList();
            rows.add(row(RowKind.REGION, region.getKey(), names.get(region.getKey()), 0, inRegion));
            if (!open(depth, PeriodSalesDepth.FAMILY, expanded, region.getKey())) {
                continue;
            }
            for (var family : region.getValue().entrySet()) {
                List<Article> inFamily = family.getValue().stream().flatMap(code -> bySubfamily.get(code).stream())
                        .toList();
                rows.add(row(RowKind.FAMILY, family.getKey(), names.get(family.getKey()), 1, inFamily));
                if (!open(depth, PeriodSalesDepth.SUBFAMILY, expanded, family.getKey())) {
                    continue;
                }
                for (String subfamily : family.getValue().stream().sorted().toList()) {
                    List<Article> inSubfamily = bySubfamily.get(subfamily);
                    rows.add(row(RowKind.SUBFAMILY, subfamily, names.get(subfamily), 2, inSubfamily));
                    if (open(depth, PeriodSalesDepth.ARTICLE, expanded, subfamily)) {
                        articles(rows, inSubfamily, 3);
                    }
                }
            }
        }
        if (!unassigned.isEmpty()) {
            rows.add(row(RowKind.UNASSIGNED, "", "Bez nomenklatury", 0, unassigned));
            if (open(depth, PeriodSalesDepth.ARTICLE, expanded, UNASSIGNED)) {
                articles(rows, unassigned, 1);
            }
        }
        return rows;
    }

    private static boolean open(PeriodSalesDepth depth, PeriodSalesDepth needed, Set<String> expanded,
            String code) {
        return depth.ordinal() >= needed.ordinal() || expanded.contains(code);
    }

    private static void articles(List<PrintRow> rows, List<Article> articles, int indent) {
        articles.stream()
                .sorted(Comparator.comparing((Article article) -> article.current().saleValueGross()).reversed()
                        .thenComparing(article -> article.previous().saleValueGross(), Comparator.reverseOrder())
                        .thenComparing(Article::itm8))
                .forEach(article -> rows.add(new PrintRow(RowKind.ARTICLE, article.itm8(), article.name(),
                        article.ean(), article.brand(), indent, article.previous(), article.current())));
    }

    private static PrintRow row(RowKind kind, String code, String name, int indent, List<Article> articles) {
        SalesFigures previous = articles.stream().map(Article::previous).reduce(SalesFigures.ZERO,
                SalesFigures::plus);
        SalesFigures current = articles.stream().map(Article::current).reduce(SalesFigures.ZERO, SalesFigures::plus);
        return new PrintRow(kind, code, name, null, null, indent, previous, current);
    }

    private static SalesFigures figures(SaleRepository.ComparisonRow row, boolean previous) {
        return previous
                ? new SalesFigures(row.getPreviousQuantity(), row.getPreviousCostValue(),
                        row.getPreviousSaleValueGross(), row.getPreviousSaleValueNet(), row.getPreviousMarginValue())
                : new SalesFigures(row.getCurrentQuantity(), row.getCurrentCostValue(),
                        row.getCurrentSaleValueGross(), row.getCurrentSaleValueNet(), row.getCurrentMarginValue());
    }

    private static boolean isZero(SalesFigures figures) {
        return figures.quantity().signum() == 0 && figures.saleValueGross().signum() == 0
                && figures.saleValueNet().signum() == 0 && figures.marginValue().signum() == 0;
    }

    private static String depthLabel(PeriodSalesDepth depth) {
        return switch (depth) {
            case REGION -> "Rejony";
            case FAMILY -> "Rejony i rodziny";
            case SUBFAMILY -> "Do podrodzin";
            case ARTICLE -> "Do artykułów";
        };
    }

    private static LocalDate min(LocalDate a, LocalDate b) {
        return a.isBefore(b) ? a : b;
    }

    private static LocalDate max(LocalDate a, LocalDate b) {
        return a.isAfter(b) ? a : b;
    }
}
