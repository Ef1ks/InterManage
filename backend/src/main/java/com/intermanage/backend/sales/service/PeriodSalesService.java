package com.intermanage.backend.sales.service;

import java.math.BigDecimal;
import java.text.Collator;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.Percent;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.component.XlsxWriter;
import com.intermanage.backend.common.component.XlsxWriter.Cell;
import com.intermanage.backend.common.component.XlsxWriter.Column;
import com.intermanage.backend.common.component.XlsxWriter.Row;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.document.repository.DocumentLineRepository.LastSupplier;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.product.dto.ArticleLinkSource;
import com.intermanage.backend.product.dto.ArticleLinks;
import com.intermanage.backend.product.service.ArticleStoreLinkService;
import com.intermanage.backend.sales.component.JoinedSales;
import com.intermanage.backend.sales.component.JoinedSales.JoinedArticle;
import com.intermanage.backend.sales.component.LinkedSales;
import com.intermanage.backend.sales.component.LinkedSales.LinkedArticle;
import com.intermanage.backend.sales.component.PeriodSalesPdf;
import com.intermanage.backend.sales.component.PeriodSalesPdf.Section;
import com.intermanage.backend.sales.component.PeriodSlices;
import com.intermanage.backend.sales.component.PeriodSlices.Slice;
import com.intermanage.backend.sales.component.TopSalesPdf;
import com.intermanage.backend.sales.dto.PeriodSalesDepth;
import com.intermanage.backend.sales.dto.PeriodSalesReport;
import com.intermanage.backend.sales.dto.PeriodSalesReport.Article;
import com.intermanage.backend.sales.dto.PeriodSalesReport.Brand;
import com.intermanage.backend.sales.dto.PeriodSalesReport.Figures;
import com.intermanage.backend.sales.dto.PeriodSalesReport.Node;
import com.intermanage.backend.sales.dto.PeriodSalesReport.StoreSales;
import com.intermanage.backend.sales.dto.PeriodSalesRequest;
import com.intermanage.backend.sales.dto.PeriodSalesSlice;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.sales.repository.SaleRepository.ArticleSales;
import com.intermanage.backend.sales.service.PeriodSummaryService.ExportFile;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Sprzedaż za okres bez porównania: cała sprzedaż sklepu po nomenklaturze (rejon → rodzina → podrodzina →
 * artykuł), zawężona filtrami nomenklatury, marki, ostatniego dostawcy i wyszukiwania. Sumy każdej pozycji liczą się
 * tylko z artykułów, które przeszły filtry, więc ekran i wydruk pokazują tylko wyfiltrowaną sprzedaż. Wydruk schodzi
 * do wybranego poziomu.
 * <p>
 * Pozycja „Bez nomenklatury” zbiera sprzedaż artykułów spoza kartoteki i bez podrodziny. Marka jak w topach: z
 * kartoteki, bez wielkości liter i nadmiarowych spacji; dostawca to dostawca ostatniego przyjęcia PZ artykułu.
 * <p>
 * Z {@code joinStores} raport sumuje sprzedaż kilku sklepów ({@link JoinedSales}), też w podziale, wydruku i Excelu.
 */
@Service
public class PeriodSalesService {

    /** Kod rozwijanej pozycji „Bez nomenklatury”. */
    public static final String UNASSIGNED_PARENT = "brak";
    /** {@code parent} listy wszystkich artykułów raportu bez nomenklatury, alfabetycznie (poziom „Artykuły”). */
    public static final String ALL_PARENT = "wszystkie";
    /** Klucz płaskiej listy artykułów w {@code Section.articles} przy poziomie artykułów. */
    public static final String ALL_ARTICLES = "*";
    /**
     * Najdłuższy okres: 5 lat (z latami przestępnymi), także w {@code features/sales/periods.ts}. Pełne miesiące
     * liczą się z sum miesięcznych, więc dłuższy okres to niewiele więcej wierszy.
     */
    public static final int MAX_DAYS = ReportPeriod.MAX_DAYS;
    /** Najwięcej sklepów złączonych w jednym raporcie, razem z bieżącym. */
    public static final int MAX_JOINED_STORES = 10;
    private static final String UNASSIGNED = "";
    private static final int SUBFAMILY_LENGTH = 6;
    private static final int SUPPLIER_BATCH = 5000;

    private final SaleRepository sales;
    private final NomenclatureRepository nomenclatures;
    private final DocumentLineRepository lines;
    private final StoreRepository stores;
    private final SupplierRepository supplierList;
    private final AppUserRepository users;
    private final PeriodSalesPdf reportPdf;
    private final XlsxWriter xlsx;
    private final CounterReportService counterReports;
    private final ArticleStoreLinkService articleLinks;
    private final LinkedSales linkedSales;

    public PeriodSalesService(SaleRepository sales, NomenclatureRepository nomenclatures,
            DocumentLineRepository lines, StoreRepository stores, SupplierRepository supplierList,
            AppUserRepository users, PeriodSalesPdf reportPdf, XlsxWriter xlsx, CounterReportService counterReports,
            ArticleStoreLinkService articleLinks, LinkedSales linkedSales) {
        this.linkedSales = linkedSales;
        this.sales = sales;
        this.nomenclatures = nomenclatures;
        this.lines = lines;
        this.stores = stores;
        this.supplierList = supplierList;
        this.users = users;
        this.reportPdf = reportPdf;
        this.xlsx = xlsx;
        this.counterReports = counterReports;
        this.articleLinks = articleLinks;
    }

    /** Raport, z porównaniem ze sklepem {@code compareStore} (tylko swoim albo zaprzyjaźnionym, inaczej 403). */
    @Transactional(readOnly = true)
    public PeriodSalesReport report(UUID storeId, PeriodSalesRequest request, UUID userId) {
        return compute(scope(storeId, request, userId), request).report();
    }

    /** Sklepy raportu z nazwami nomenklatury, czytane raz także przy podziale na wiele okresów. */
    private Scope scope(UUID storeId, PeriodSalesRequest request, UUID userId) {
        check(request);
        UUID other = otherStore(storeId, request, userId);
        List<UUID> ids = joinedStores(storeId, request, userId);
        if (other != null && ids.size() > 1) {
            throw ApiException.badRequest("Wybierz porównanie ze sklepem albo złączenie sklepów, nie oba naraz");
        }
        Map<String, String> names = new HashMap<>();
        Stream.concat(ids.stream(), Stream.ofNullable(other))
                .flatMap(id -> nomenclatures.findAllByStore(id).stream())
                .forEach(nomenclature -> names.putIfAbsent(nomenclature.getCode(), nomenclature.getName()));
        List<StoreSales> joined = ids.size() < 2 ? List.of() : ids.stream().map(id -> {
            Store store = stores.findById(id).orElseThrow();
            return new StoreSales(id, store.getNumber(), store.getName(), sales.findCoverage(id).getLastDate(), 0,
                    null);
        }).toList();
        List<UUID> paired = other == null ? ids : List.of(storeId, other);
        ArticleLinks links = articleLinks.between(paired);
        String otherNumber = other == null ? null : stores.findById(other).orElseThrow().getNumber();
        return new Scope(ids, other, otherNumber, names, joined, links, new JoinedSales(paired, links));
    }

    /** Bieżący sklep i złączone z nim (bez powtórzeń); sklep spoza listy porównań to 403. */
    private List<UUID> joinedStores(UUID storeId, PeriodSalesRequest request, UUID userId) {
        Set<UUID> ids = new LinkedHashSet<>(List.of(storeId));
        if (request.joinStores() != null) {
            request.joinStores().stream().filter(id -> id != null).forEach(ids::add);
        }
        if (ids.size() > MAX_JOINED_STORES) {
            throw ApiException.badRequest("Złączyć można najwyżej " + MAX_JOINED_STORES + " sklepów naraz");
        }
        if (ids.size() > 1) {
            Set<UUID> allowed = userId == null ? Set.of() : counterReports.options(storeId, userId).stream()
                    .map(option -> option.id()).collect(Collectors.toSet());
            if (ids.stream().skip(1).anyMatch(id -> !allowed.contains(id))) {
                throw ApiException.forbidden("Złączyć można tylko swoje sklepy i sklepy zaprzyjaźnione");
            }
        }
        return List.copyOf(ids);
    }

    /** Drugi sklep porównania albo {@code null}; sklep spoza listy porównań (jak w raporcie lady) to 403. */
    private UUID otherStore(UUID storeId, PeriodSalesRequest request, UUID userId) {
        UUID other = request.compareStore();
        if (other == null || other.equals(storeId)) {
            return null;
        }
        if (userId == null || counterReports.options(storeId, userId).stream()
                .noneMatch(option -> option.id().equals(other))) {
            throw ApiException.forbidden("Porównać można tylko swoje sklepy i sklepy zaprzyjaźnione");
        }
        return other;
    }

    /**
     * EAN-y wszystkich artykułów raportu z tymi samymi filtrami, od największej sprzedaży, bez powtórzeń i bez
     * artykułów bez kodu: do pliku .lst (lista EAN-ów jak we wprowadzaniu danych).
     */
    @Transactional(readOnly = true)
    public List<String> eans(UUID storeId, PeriodSalesRequest request, UUID userId) {
        return compute(scope(storeId, request.withoutCompare(), userId), request).articles().stream().sorted(BY_SALE).map(ArticleSales::getEan)
                .filter(ean -> ean != null && ean.matches("\\d{1,14}")).distinct().toList();
    }

    /**
     * Artykuły jednej podrodziny ({@code parent}) albo pozycji „Bez nomenklatury”, od największej sprzedaży;
     * {@code wszystkie} = wszystkie artykuły raportu bez podziału na nomenklaturę, alfabetycznie.
     */
    @Transactional(readOnly = true)
    public List<Article> articles(UUID storeId, PeriodSalesRequest request, UUID userId) {
        Scope scope = scope(storeId, request, userId);
        UUID other = scope.other();
        String parent = request.parent() == null ? "" : request.parent().trim();
        if (ALL_PARENT.equals(parent)) {
            Computed computed = compute(scope, request);
            return merged(scope, computed.articles(), computed.otherArticles(), true);
        }
        boolean unassigned = UNASSIGNED_PARENT.equals(parent);
        if (!unassigned && !parent.matches("\\d{" + SUBFAMILY_LENGTH + "}")) {
            throw ApiException.badRequest("Podaj podrodzinę do rozwinięcia");
        }
        sales.tuneForReport();
        if (scope.isJoined()) {
            // Podrodzina złączonego artykułu bywa z innego sklepu, więc grupę wybieramy dopiero po złączeniu.
            String key = unassigned ? UNASSIGNED : parent;
            return merged(scope, ours(scope, request).articles().stream()
                    .filter(article -> subfamilyOf(article).equals(key)).toList(), List.of(), false);
        }
        List<ArticleSales> ours = groupArticles(storeId, request, parent, unassigned);
        List<ArticleSales> theirs = List.of();
        if (other != null && scope.links().isEmpty()) {
            theirs = groupArticles(other, request, parent, unassigned);
        } else if (other != null) {
            // Połączony artykuł stoi w naszej podrodzinie, więc grupę wybieramy dopiero po opisaniu go.
            String key = unassigned ? UNASSIGNED : parent;
            theirs = theirs(scope, request).stream().filter(article -> subfamilyOf(article).equals(key)).toList();
        }
        return merged(scope, ours, theirs, false);
    }

    private List<ArticleSales> groupArticles(UUID storeId, PeriodSalesRequest request, String parent,
            boolean unassigned) {
        List<ArticleSales> found = unassigned ? sales.sumArticles(storeId, request.from(), request.to())
                : sales.sumGroupArticles(storeId, request.from(), request.to(), parent);
        String key = unassigned ? UNASSIGNED : parent;
        return filtered(storeId, found.stream().filter(article -> subfamilyOf(article).equals(key)).toList(),
                request);
    }

    /**
     * Nasze artykuły z dołożoną sprzedażą drugiego sklepu (ten sam krajowy ITM8 albo artykuł połączony ręcznie, jak
     * w {@link JoinedSales}), a artykuły sprzedane tylko u niego z zerami u nas. {@code byName}: alfabetycznie, inaczej od naszej największej sprzedaży, potem od jego.
     */
    private static List<Article> merged(Scope scope, List<ArticleSales> ours, List<ArticleSales> theirs,
            boolean byName) {
        if (scope.other() == null) {
            return ours.stream().sorted(byName ? BY_NAME : BY_SALE).map(article -> article(scope, article, null))
                    .toList();
        }
        Map<Object, List<ArticleSales>> theirsByKey = theirs.stream().collect(Collectors.groupingBy(
                article -> scope.join().key(1, article.getItm8()), LinkedHashMap::new, Collectors.toList()));
        List<Article> result = new ArrayList<>();
        ours.forEach(article -> result.add(article(scope, article,
                theirsByKey.remove(scope.join().key(0, article.getItm8())))));
        theirsByKey.values().forEach(sold -> result.add(onlyTheirs(scope, sold)));
        Comparator<Article> order = byName ? ARTICLE_BY_NAME
                : Comparator.comparing((Article article) -> article.figures().saleValueGross()).reversed()
                        .thenComparing(article -> article.other().saleValueGross(), Comparator.reverseOrder())
                        .thenComparing(Article::itm8);
        return result.stream().sorted(order).toList();
    }

    /** Sumy każdego okresu podziału na ekranie (ten sam podział i filtry co wydruk). Bez podziału pusta lista. */
    @Transactional(readOnly = true)
    public List<PeriodSalesSlice> periods(UUID storeId, PeriodSalesRequest request, UUID userId) {
        check(request);
        List<Slice> slices = slices(request);
        if (slices.getFirst().label() == null) {
            return List.of();
        }
        Scope scope = scope(storeId, request.withoutCompare(), userId);
        return slices.stream().map(slice -> {
            PeriodSalesReport part = compute(scope, request.withRange(slice.from(), slice.to())).report();
            return new PeriodSalesSlice(slice.label(), slice.from(), slice.to(), part.articleCount(), part.total());
        }).toList();
    }

    @Transactional(readOnly = true)
    public ExportFile pdf(UUID storeId, PeriodSalesRequest request, UUID userId) {
        Scope scope = scope(storeId, request.withoutCompare(), userId);
        Computed computed = compute(scope, request);
        if (computed.articles().isEmpty()) {
            throw ApiException.badRequest("Brak sprzedaży do wydruku");
        }
        PeriodSalesDepth depth = depthOf(request);
        List<Section> sections = sections(scope, request, computed, depth);
        Store store = stores.findById(storeId).orElseThrow();
        String printedBy = userId != null ? users.findById(userId).map(AppUser::getDisplayName).orElse(null) : null;
        byte[] content = reportPdf.pdf(storesLabel(scope, store), scope.isJoined() ? "" : " · " + store.getName(),
                computed.report(), depth, sections,
                PeriodSlices.describe(request.breakdown(), request.weekStart()),
                filterNotes(storeId, request, scope.names()), printedBy);
        return new ExportFile("sprzedaz-" + fileLabel(scope, store) + "-" + request.from() + "-" + request.to() + ".pdf",
                "application/pdf", content);
    }

    /**
     * Excel: te same wiersze co wydruk do wybranego poziomu, kwoty jako liczby. Z podziałem pierwsza kolumna to okres,
     * a każdy okres ma swoje wiersze i „Razem”, żeby dało się je filtrować i zestawiać w Excelu.
     */
    @Transactional(readOnly = true)
    public ExportFile xlsx(UUID storeId, PeriodSalesRequest request, UUID userId) {
        Scope scope = scope(storeId, request, userId);
        UUID other = scope.other();
        Computed computed = compute(scope, request);
        if (computed.articles().isEmpty() && computed.otherArticles().isEmpty()) {
            throw ApiException.badRequest("Brak sprzedaży do eksportu");
        }
        PeriodSalesDepth depth = depthOf(request);
        List<Section> sections = sections(scope, request, computed, depth);
        boolean split = sections.getFirst().title() != null;
        boolean compare = other != null;
        List<Row> rows = new ArrayList<>();
        for (Section section : sections) {
            if (section.report().articleCount() == 0 && !hasOther(section.report())) {
                continue;
            }
            List<Row> sectionRows = sectionRows(section, depth);
            sectionRows.forEach(row -> rows.add(split ? withPeriod(section.title(), row) : row));
        }
        if (split) {
            PeriodSalesReport report = computed.report();
            rows.add(withPeriod(Cell.bold("Cały okres"), figuresRow(Cell.bold("Razem"), null, Cell.bold("Razem"),
                    null, null, null, report.total(), report.otherTotal(), report.total().saleValueGross(), true)));
        }
        // Na końcu udział każdego złączonego sklepu w całym okresie.
        for (StoreSales joined : computed.report().stores()) {
            Row row = figuresRow("Sklep", joined.number(), PeriodSalesPdf.storeLabel(joined, request.to()), null, null,
                    null, joined.figures(), null, computed.report().total().saleValueGross(), false);
            rows.add(split ? withPeriod("Cały okres", row) : row);
        }
        Store store = stores.findById(storeId).orElseThrow();
        String otherNumber = compare ? stores.findById(other).map(Store::getNumber).orElse("") : null;
        List<Row> intro = new ArrayList<>();
        intro.add(Row.of(Cell.bold("Sprzedaż za okres · " + storesLabel(scope, store) + " · " + request.from() + " – "
                + request.to() + " · artykułów: " + computed.report().articleCount()
                + (compare ? " · porównanie ze sklepem " + otherNumber + " (artykułów: "
                        + computed.report().otherArticleCount() + ")" : ""))));
        List<String> notes = filterNotes(storeId, request, scope.names());
        String breakdown = PeriodSlices.describe(request.breakdown(), request.weekStart());
        intro.add(Row.of((breakdown != null ? "Podział: " + breakdown + ", udział w okresie. " : "")
                + "Marża od sprzedaży brutto, zakup w cenach FIFO. "
                + (notes.isEmpty() ? scope.isJoined() ? "Cała sprzedaż sklepów." : "Cała sprzedaż sklepu." : "Filtry: " + String.join(" · ", notes))));
        List<Column> columns = new ArrayList<>(split ? PERIOD_XLSX_COLUMNS : XLSX_COLUMNS);
        if (compare) {
            columns.add(new Column("Ilość · sklep " + otherNumber, 13));
            columns.add(new Column("Sprzedaż brutto · sklep " + otherNumber, 17));
            columns.add(new Column("Marża · sklep " + otherNumber, 14));
            columns.add(new Column("Marża % · sklep " + otherNumber, 12));
        }
        byte[] content = xlsx.writeRows("Sprzedaż", intro, columns, rows);
        return new ExportFile("sprzedaz-" + fileLabel(scope, store) + "-" + request.from() + "-" + request.to() + ".xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", content);
    }

    /** „sklep 10025” albo „sklepy 10025, 9575 łącznie”. */
    private static String storesLabel(Scope scope, Store store) {
        return scope.isJoined() ? "sklepy " + scope.joined().stream().map(StoreSales::number)
                .collect(Collectors.joining(", ")) + " łącznie" : "sklep " + store.getNumber();
    }

    private static String fileLabel(Scope scope, Store store) {
        return scope.isJoined() ? "lacznie-" + scope.ids().size() + "-sklepow" : store.getNumber();
    }

    private static PeriodSalesDepth depthOf(PeriodSalesRequest request) {
        return request.depth() == null ? PeriodSalesDepth.FAMILY : request.depth();
    }

    /**
     * Bez podziału jedna sekcja z policzonego raportu, z podziałem każdy okres liczony osobno z tymi samymi filtrami.
     * Za dużo okresów (np. dni z kilku lat) to błąd, bo każdy okres to osobne zapytanie i kilka stron wydruku.
     */
    private List<Section> sections(Scope scope, PeriodSalesRequest request, Computed computed,
            PeriodSalesDepth depth) {
        List<Slice> slices = slices(request);
        if (slices.getFirst().label() == null) {
            return List.of(new Section(null, computed.report(), articlesBySubfamily(scope, computed, depth)));
        }
        List<Section> sections = new ArrayList<>();
        for (Slice slice : slices) {
            Computed part = compute(scope, request.withRange(slice.from(), slice.to()));
            sections.add(new Section(slice.label(), part.report(), articlesBySubfamily(scope, part, depth)));
        }
        return sections;
    }

    private static List<Slice> slices(PeriodSalesRequest request) {
        List<Slice> slices = PeriodSlices.split(request.from(), request.to(), request.breakdown(),
                request.weekStart());
        if (slices.size() > MAX_SLICES) {
            throw ApiException.badRequest("Podział daje " + slices.size() + " okresów, najwyżej " + MAX_SLICES
                    + ". Wybierz dłuższe okresy podziału albo krótszy okres raportu");
        }
        return slices;
    }

    private static Map<String, List<Article>> articlesBySubfamily(Scope scope, Computed computed,
            PeriodSalesDepth depth) {
        Map<String, List<Article>> articles = new HashMap<>();
        if (depth == PeriodSalesDepth.ARTICLE) {
            articles.put(ALL_ARTICLES, merged(scope, computed.articles(), computed.otherArticles(), true));
        }
        return articles;
    }

    private static List<Row> sectionRows(Section section, PeriodSalesDepth depth) {
        PeriodSalesReport report = section.report();
        Map<String, List<Article>> articles = section.articles();
        BigDecimal total = report.total().saleValueGross();
        List<Row> rows = new ArrayList<>();
        if (depth == PeriodSalesDepth.ARTICLE) {
            // Artykuły bez nomenklatury, alfabetycznie, jak tabela na stronie.
            articleRows(rows, articles.get(ALL_ARTICLES), total);
            rows.add(figuresRow(Cell.bold("Razem"), null, Cell.bold("Razem"), null, null, null, report.total(),
                    report.otherTotal(), total, true));
            return rows;
        }
        for (Node region : report.regions()) {
            rows.add(nodeRow("Rejon", region, total, true));
            if (region.code().isEmpty()) {
                if (depth != PeriodSalesDepth.REGION) {
                    articleRows(rows, articles.get(UNASSIGNED), total);
                }
                continue;
            }
            if (depth == PeriodSalesDepth.REGION) {
                continue;
            }
            for (Node family : region.children()) {
                rows.add(nodeRow("Rodzina", family, total, depth != PeriodSalesDepth.FAMILY));
                if (depth == PeriodSalesDepth.FAMILY) {
                    continue;
                }
                for (Node subfamily : family.children()) {
                    rows.add(nodeRow("Podrodzina", subfamily, total, depth == PeriodSalesDepth.ARTICLE));
                    if (depth == PeriodSalesDepth.ARTICLE) {
                        articleRows(rows, articles.get(subfamily.code()), total);
                    }
                }
            }
        }
        rows.add(figuresRow(Cell.bold("Razem"), null, Cell.bold("Razem"), null, null, null, report.total(),
                report.otherTotal(), total, true));
        return rows;
    }

    private static Row withPeriod(Object period, Row row) {
        List<Object> cells = new ArrayList<>();
        cells.add(period);
        cells.addAll(row.cells());
        return new Row(cells, row.outlineLevel());
    }

    /** Najwięcej okresów w podziale: dni z czterech miesięcy, tygodnie z ponad dwóch lat. */
    static final int MAX_SLICES = 125;

    private static final List<Column> XLSX_COLUMNS = List.of(new Column("Poziom", 12), new Column("Kod", 10),
            new Column("Nazwa", 40), new Column("ITM8", 10), new Column("EAN", 15), new Column("Marka", 18),
            new Column("Ilość", 11), new Column("Zakup FIFO", 13), new Column("Sprzedaż netto", 14),
            new Column("Sprzedaż brutto", 15), new Column("Marża", 13), new Column("Marża %", 9),
            new Column("Udział %", 9));

    private static final List<Column> PERIOD_XLSX_COLUMNS = Stream
            .concat(Stream.of(new Column("Okres", 26)), XLSX_COLUMNS.stream()).toList();

    private static Row nodeRow(String level, Node node, BigDecimal total, boolean bold) {
        String name = node.code().isEmpty() ? "Bez nomenklatury"
                : node.name() != null ? TopSalesPdf.nomenclatureName(node.name()) : "Brak nazwy w nomenklaturze";
        Object code = node.code().isEmpty() ? null : TopSalesPdf.spaced(node.code());
        return figuresRow(bold ? Cell.bold(level) : level, code, bold ? Cell.bold(name) : name, null, null, null,
                node.figures(), node.other(), total, bold);
    }

    private static void articleRows(List<Row> rows, List<Article> articles, BigDecimal total) {
        if (articles == null) {
            return;
        }
        for (Article article : articles) {
            rows.add(figuresRow("Artykuł", null, articleName(article),
                    article.itm8().replaceFirst("^0+", ""), article.ean(), article.brand(), article.figures(),
                    article.other(), total, false));
        }
    }

    private static String articleName(Article article) {
        return (article.name() != null ? article.name() : "Brak w kartotece")
                + (article.localStore() != null ? " (sklep " + article.localStore() + ")" : "");
    }

    /** Wiersz Excela; {@code other} (sprzedaż drugiego sklepu) dokłada cztery kolumny na końcu. */
    private static Row figuresRow(Object level, Object code, Object name, Object itm8, Object ean, Object brand,
            Figures figures, Figures other, BigDecimal total, boolean bold) {
        List<Object> cells = new ArrayList<>(Arrays.asList(level, code, name, itm8, ean, brand,
                bold ? Cell.bold(figures.quantity()) : figures.quantity(), money(figures.costValue(), bold),
                money(figures.saleValueNet(), bold), money(figures.saleValueGross(), bold),
                money(figures.marginValue(), bold), figures.marginPercent(),
                Percent.of(figures.saleValueGross(), total)));
        if (other != null) {
            cells.addAll(Arrays.asList(bold ? Cell.bold(other.quantity()) : other.quantity(),
                    money(other.saleValueGross(), bold), money(other.marginValue(), bold), other.marginPercent()));
        }
        return Row.of(cells.toArray());
    }

    private static boolean hasOther(PeriodSalesReport report) {
        return report.otherArticleCount() != null && report.otherArticleCount() > 0;
    }

    private static Cell money(BigDecimal value, boolean bold) {
        return bold ? Cell.boldMoney(value) : Cell.money(value);
    }

    /**
     * Drzewo raportu z naszych artykułów; z drugim sklepem ({@code other}) drzewo obejmuje też pozycje sprzedane tylko
     * u niego (u nas zera), a każda pozycja dostaje jego sumy z tymi samymi filtrami.
     */
    private Computed compute(Scope scope, PeriodSalesRequest request) {
        check(request);
        sales.tuneForReport();
        UUID other = scope.other();
        Ours sold = ours(scope, request);
        Map<String, Integer> brandCounts = new TreeMap<>();
        sold.inNomenclature().stream().map(article -> TopSalesService.brandKey(article.getBrand()))
                .filter(key -> !key.isEmpty()).forEach(key -> brandCounts.merge(key, 1, Integer::sum));
        List<Brand> brands = brandCounts.entrySet().stream()
                .map(entry -> new Brand(entry.getKey(), entry.getValue())).toList();
        List<ArticleSales> articles = sold.articles();
        boolean compare = other != null;
        List<ArticleSales> theirs = compare ? theirs(scope, request) : List.of();

        Map<String, String> names = scope.names();
        Map<String, List<ArticleSales>> ours = bySubfamily(articles);
        Map<String, List<ArticleSales>> their = bySubfamily(theirs);
        Map<String, Map<String, Set<String>>> tree = new TreeMap<>(CODE_ORDER);
        Stream.concat(ours.keySet().stream(), their.keySet().stream()).forEach(subfamily -> {
            String region = subfamily.isEmpty() ? UNASSIGNED : subfamily.substring(0, 2);
            String family = subfamily.isEmpty() ? UNASSIGNED : subfamily.substring(0, 4);
            tree.computeIfAbsent(region, code -> new TreeMap<>(CODE_ORDER))
                    .computeIfAbsent(family, code -> new TreeSet<>(CODE_ORDER)).add(subfamily);
        });
        List<Node> regions = new ArrayList<>();
        tree.forEach((region, families) -> {
            List<Node> familyNodes = new ArrayList<>();
            List<ArticleSales> inRegion = new ArrayList<>();
            List<ArticleSales> theirsInRegion = new ArrayList<>();
            families.forEach((family, subfamilies) -> {
                List<Node> subfamilyNodes = new ArrayList<>();
                List<ArticleSales> inFamily = new ArrayList<>();
                List<ArticleSales> theirsInFamily = new ArrayList<>();
                subfamilies.forEach(subfamily -> {
                    List<ArticleSales> group = ours.getOrDefault(subfamily, List.of());
                    List<ArticleSales> theirGroup = their.getOrDefault(subfamily, List.of());
                    subfamilyNodes.add(new Node(subfamily, names.get(subfamily), "SUBFAMILY", figures(group),
                            group.size(), compare ? figures(theirGroup) : null, List.of()));
                    inFamily.addAll(group);
                    theirsInFamily.addAll(theirGroup);
                });
                familyNodes.add(new Node(family, names.get(family), "FAMILY", figures(inFamily), inFamily.size(),
                        compare ? figures(theirsInFamily) : null, subfamilyNodes));
                inRegion.addAll(inFamily);
                theirsInRegion.addAll(theirsInFamily);
            });
            regions.add(new Node(region, region.isEmpty() ? null : names.get(region), "REGION", figures(inRegion),
                    inRegion.size(), compare ? figures(theirsInRegion) : null,
                    region.isEmpty() ? List.of() : familyNodes));
        });
        PeriodSalesReport report = new PeriodSalesReport(request.from(), request.to(), figures(articles),
                articles.size(), brands, regions, compare ? figures(theirs) : null, compare ? theirs.size() : null,
                sold.stores());
        return new Computed(report, articles, theirs);
    }

    /**
     * Nasza sprzedaż z filtrami, a przy złączeniu suma sklepów. Nomenklatura, marka i wyszukiwanie działają na
     * złączonym artykule, więc sprzedaż artykułu wchodzi ze wszystkich sklepów albo z żadnego; dostawca jest
     * sprawdzany w każdym sklepie osobno, z jego przyjęć.
     */
    private Ours ours(Scope scope, PeriodSalesRequest request) {
        if (!scope.isJoined()) {
            UUID storeId = scope.ids().getFirst();
            List<ArticleSales> inNomenclature = inNomenclature(storeId, request);
            return new Ours(inNomenclature, filtered(storeId, inNomenclature, request), List.of());
        }
        sales.tuneForReport();
        JoinedSales join = scope.join();
        List<List<ArticleSales>> all = scope.ids().stream()
                .map(id -> sales.sumArticles(id, request.from(), request.to())).toList();
        List<String> codes = present(request.nomenclatures());
        List<JoinedArticle> inNomenclature = join.join(all, all).stream()
                .filter(article -> inCodes(article, codes)).toList();
        Set<Object> shown = matching(inNomenclature, request).stream().map(join::key).collect(Collectors.toSet());
        List<List<ArticleSales>> filtered = IntStream.range(0, all.size())
                .mapToObj(store -> supplied(scope.ids().get(store), all.get(store).stream()
                        .filter(article -> shown.contains(join.key(store, article.getItm8()))).toList(), request))
                .toList();
        List<StoreSales> totals = IntStream.range(0, all.size()).mapToObj(store -> {
            StoreSales info = scope.joined().get(store);
            return new StoreSales(info.id(), info.number(), info.name(), info.lastSaleDate(),
                    filtered.get(store).size(), figures(filtered.get(store)));
        }).toList();
        return new Ours(List.copyOf(inNomenclature), List.copyOf(join.join(all, filtered)), totals);
    }

    /** Sprzedaż sklepu porównania z tymi samymi filtrami; artykuł połączony z naszym ma nasz opis i podrodzinę. */
    private List<ArticleSales> theirs(Scope scope, PeriodSalesRequest request) {
        List<String> codes = present(request.nomenclatures());
        return filtered(scope.other(), linkedSales.sumArticles(scope.ids().getFirst(), scope.other(), request.from(),
                request.to(), scope.links()).stream().filter(article -> inCodes(article, codes)).toList(), request);
    }

    /** Sprzedaż artykułów sklepu w okresie, tylko z wybranej nomenklatury (początek kodu podrodziny). */
    private List<ArticleSales> inNomenclature(UUID storeId, PeriodSalesRequest request) {
        List<String> codes = present(request.nomenclatures());
        return sales.sumArticles(storeId, request.from(), request.to()).stream()
                .filter(article -> inCodes(article, codes))
                .toList();
    }

    private static boolean inCodes(ArticleSales article, List<String> codes) {
        return codes.isEmpty() || (article.getSubfamilyCode() != null
                && codes.stream().anyMatch(article.getSubfamilyCode()::startsWith));
    }

    private static Map<String, List<ArticleSales>> bySubfamily(List<ArticleSales> articles) {
        Map<String, List<ArticleSales>> result = new HashMap<>();
        articles.forEach(article -> result.computeIfAbsent(subfamilyOf(article), code -> new ArrayList<>())
                .add(article));
        return result;
    }

    /** Filtry marki, dostawcy i wyszukiwania; nomenklatura jest sprawdzana osobno. */
    private List<ArticleSales> filtered(UUID storeId, List<ArticleSales> articles, PeriodSalesRequest request) {
        return supplied(storeId, matching(articles, request), request);
    }

    /** Filtry marki i wyszukiwania. */
    private static <T extends ArticleSales> List<T> matching(List<T> articles, PeriodSalesRequest request) {
        Set<String> brands = present(request.brands()).stream().map(TopSalesService::brandKey)
                .filter(key -> !key.isEmpty()).collect(Collectors.toSet());
        List<String> words = request.query() == null ? List.of()
                : List.of(normalize(request.query()).split("\\s+")).stream().filter(word -> !word.isEmpty()).toList();
        return articles.stream()
                .filter(article -> brands.isEmpty() || brands.contains(TopSalesService.brandKey(article.getBrand())))
                .filter(article -> words.isEmpty() || matches(article, words))
                .toList();
    }

    /** Filtr ostatniego dostawcy z przyjęć PZ tego sklepu. */
    private List<ArticleSales> supplied(UUID storeId, List<ArticleSales> result, PeriodSalesRequest request) {
        Set<String> suppliers = present(request.suppliers()).stream().map(String::trim).collect(Collectors.toSet());
        if (suppliers.isEmpty() || result.isEmpty()) {
            return result;
        }
        List<String> itm8s = result.stream().map(ArticleSales::getItm8).toList();
        Set<String> supplied = new HashSet<>();
        for (int start = 0; start < itm8s.size(); start += SUPPLIER_BATCH) {
            lines.findLastSuppliers(storeId, itm8s.subList(start, Math.min(itm8s.size(), start + SUPPLIER_BATCH)))
                    .stream().filter(last -> suppliers.contains(last.getSupplierCode().trim()))
                    .map(LastSupplier::getItm8).forEach(supplied::add);
        }
        return result.stream().filter(article -> supplied.contains(article.getItm8())).toList();
    }

    private static boolean matches(ArticleSales article, List<String> words) {
        String text = normalize(String.join(" ", nullToEmpty(article.getName()), nullToEmpty(article.getBrand()),
                nullToEmpty(article.getEan()), article.getItm8(), article.getItm8().replaceFirst("^0+", "")));
        return words.stream().allMatch(text::contains);
    }

    private List<String> filterNotes(UUID storeId, PeriodSalesRequest request, Map<String, String> names) {
        List<String> notes = new ArrayList<>();
        List<String> codes = present(request.nomenclatures());
        if (!codes.isEmpty()) {
            notes.add("nomenklatura: " + codes.stream().distinct().sorted()
                    .map(code -> TopSalesPdf.spaced(code)
                            + (names.containsKey(code) ? " " + TopSalesPdf.nomenclatureName(names.get(code)) : ""))
                    .collect(Collectors.joining(", ")));
        }
        List<String> brands = present(request.brands());
        if (!brands.isEmpty()) {
            notes.add("marka: " + brands.stream().map(TopSalesService::brandKey).distinct().sorted()
                    .collect(Collectors.joining(", ")));
        }
        List<String> suppliers = present(request.suppliers());
        if (!suppliers.isEmpty()) {
            Map<String, String> supplierNames = new HashMap<>();
            supplierList.findByStore(storeId).stream().filter(supplier -> supplier.getCode() != null)
                    .forEach(supplier -> supplierNames.putIfAbsent(supplier.getCode().trim(), supplier.getName()));
            notes.add("dostawca: " + suppliers.stream().map(String::trim).distinct().sorted()
                    .map(code -> code + (supplierNames.containsKey(code) ? " " + supplierNames.get(code) : ""))
                    .collect(Collectors.joining(", ")));
        }
        if (request.query() != null && !request.query().isBlank()) {
            notes.add("szukane: „" + request.query().trim() + "”");
        }
        return notes;
    }

    private static void check(PeriodSalesRequest request) {
        if (request.from() == null || request.to() == null) {
            throw ApiException.badRequest("Podaj okres");
        }
        ReportPeriod.check(request.from(), request.to(), MAX_DAYS);
    }

    private static String subfamilyOf(ArticleSales article) {
        String code = article.getSubfamilyCode();
        return code == null || code.length() != SUBFAMILY_LENGTH ? UNASSIGNED : code;
    }

    /** Artykuł z naszą sprzedażą; {@code theirs}: ten sam towar w drugim sklepie, {@code null} = nie sprzedał go. */
    private static Article article(Scope scope, ArticleSales article, List<ArticleSales> theirs) {
        UUID local = null;
        ArticleLinkSource link = null;
        if (article instanceof JoinedArticle joined) {
            local = joined.foreignStore();
            link = joined.link();
        } else if (scope.other() != null) {
            UUID storeId = scope.ids().getFirst();
            link = new ArticleLinkSource(storeId, article.getItm8(),
                    scope.links().linkId(storeId, article.getItm8()) != null, theirs == null);
        }
        return new Article(article.getItm8(), article.getEan(), article.getName(), article.getBrand(),
                figures(List.of(article)), theirs == null ? null : figures(theirs),
                local == null ? null : scope.numberOf(local), link);
    }

    /** Artykuł sprzedany tylko w sklepie porównania; połączony z naszym pokazuje nasz ITM8. */
    private static Article onlyTheirs(Scope scope, List<ArticleSales> sold) {
        ArticleSales article = sold.getFirst();
        String ourItm8 = article instanceof LinkedArticle linked ? linked.ourItm8() : null;
        String itm8 = ourItm8 != null ? ourItm8 : article.getItm8();
        return new Article(itm8, article.getEan(), article.getName(), article.getBrand(), figures(List.of()),
                figures(sold), ourItm8 == null && JoinedSales.isLocal(itm8) ? scope.otherNumber() : null,
                new ArticleLinkSource(ourItm8 != null ? scope.ids().getFirst() : scope.other(), itm8,
                        ourItm8 != null, ourItm8 == null));
    }

    private static Figures figures(List<ArticleSales> articles) {
        BigDecimal gross = sum(articles, ArticleSales::getSaleValueGross);
        BigDecimal margin = sum(articles, ArticleSales::getMarginValue);
        return new Figures(sum(articles, ArticleSales::getQuantity), sum(articles, ArticleSales::getCostValue), gross,
                sum(articles, ArticleSales::getSaleValueNet), margin, Percent.of(margin, gross));
    }

    private static BigDecimal sum(List<ArticleSales> articles, Function<ArticleSales, BigDecimal> value) {
        return articles.stream().map(value).filter(amount -> amount != null).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    private static List<String> present(List<String> values) {
        return values == null ? List.of()
                : values.stream().filter(value -> value != null && !value.isBlank()).map(String::trim).toList();
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** Wielkie litery bez polskich znaków, do porównania słów wyszukiwania. */
    static String normalize(String value) {
        String plain = Normalizer.normalize(value.replace('ł', 'l').replace('Ł', 'L'), Normalizer.Form.NFD)
                .replaceAll("\\p{M}", "");
        return plain.toUpperCase(Locale.ROOT).trim();
    }

    /** Kody rosnąco, pusty („Bez nomenklatury”) na końcu. */
    private static final Comparator<String> CODE_ORDER =
            Comparator.comparing(String::isEmpty).thenComparing(Comparator.naturalOrder());

    private static final Comparator<ArticleSales> BY_SALE = Comparator
            .comparing((ArticleSales article) -> article.getSaleValueGross() == null ? BigDecimal.ZERO
                    : article.getSaleValueGross())
            .reversed().thenComparing(ArticleSales::getItm8);

    /** Alfabetycznie po nazwie (polskie litery), artykuły spoza kartoteki (bez nazwy) na końcu. */
    private static final Comparator<ArticleSales> BY_NAME = Comparator
            .comparing((ArticleSales article) -> article.getName() == null || article.getName().isBlank() ? null
                    : article.getName().trim(),
                    Comparator.nullsLast(Collator.getInstance(Locale.forLanguageTag("pl-PL"))))
            .thenComparing(ArticleSales::getItm8);

    /** Alfabetycznie po nazwie jak {@link #BY_NAME}, dla artykułów z dołożonym drugim sklepem. */
    private static final Comparator<Article> ARTICLE_BY_NAME = Comparator
            .comparing((Article article) -> article.name() == null || article.name().isBlank() ? null
                    : article.name().trim(),
                    Comparator.nullsLast(Collator.getInstance(Locale.forLanguageTag("pl-PL"))))
            .thenComparing(Article::itm8);

    /** {@code otherArticles}: artykuły drugiego sklepu z tymi samymi filtrami, bez porównania pusta lista. */
    private record Computed(PeriodSalesReport report, List<ArticleSales> articles, List<ArticleSales> otherArticles) {
    }

    /** {@code inNomenclature}: po samym filtrze nomenklatury (lista marek), {@code stores}: udział złączonych sklepów. */
    private record Ours(List<ArticleSales> inNomenclature, List<ArticleSales> articles, List<StoreSales> stores) {
    }

    /**
     * {@code ids}: bieżący sklep i złączone, {@code other}: sklep porównania, {@code names}: nazwy nomenklatury,
     * {@code joined}: opisy złączonych sklepów bez liczb (puste bez złączenia), {@code links} i {@code join}:
     * połączenia artykułów złączonych sklepów albo naszego (0) i sklepu porównania (1).
     */
    private record Scope(List<UUID> ids, UUID other, String otherNumber, Map<String, String> names,
            List<StoreSales> joined, ArticleLinks links, JoinedSales join) {

        boolean isJoined() {
            return ids.size() > 1;
        }

        String numberOf(UUID storeId) {
            return joined.stream().filter(store -> store.id().equals(storeId)).map(StoreSales::number).findFirst()
                    .orElse(null);
        }
    }
}
