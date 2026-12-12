package com.intermanage.backend.sales.service;

import java.math.BigDecimal;
import java.text.Collator;
import java.text.Normalizer;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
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
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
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
    public static final int MAX_DAYS = 1827;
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

    public PeriodSalesService(SaleRepository sales, NomenclatureRepository nomenclatures,
            DocumentLineRepository lines, StoreRepository stores, SupplierRepository supplierList,
            AppUserRepository users, PeriodSalesPdf reportPdf, XlsxWriter xlsx) {
        this.sales = sales;
        this.nomenclatures = nomenclatures;
        this.lines = lines;
        this.stores = stores;
        this.supplierList = supplierList;
        this.users = users;
        this.reportPdf = reportPdf;
        this.xlsx = xlsx;
    }

    @Transactional(readOnly = true)
    public PeriodSalesReport report(UUID storeId, PeriodSalesRequest request) {
        return compute(storeId, request).report();
    }

    /**
     * EAN-y wszystkich artykułów raportu z tymi samymi filtrami, od największej sprzedaży, bez powtórzeń i bez
     * artykułów bez kodu: do pliku .lst (lista EAN-ów jak we wprowadzaniu danych).
     */
    @Transactional(readOnly = true)
    public List<String> eans(UUID storeId, PeriodSalesRequest request) {
        return compute(storeId, request).articles().stream().sorted(BY_SALE).map(ArticleSales::getEan)
                .filter(ean -> ean != null && ean.matches("\\d{1,14}")).distinct().toList();
    }

    /**
     * Artykuły jednej podrodziny ({@code parent}) albo pozycji „Bez nomenklatury”, od największej sprzedaży;
     * {@code wszystkie} = wszystkie artykuły raportu bez podziału na nomenklaturę, alfabetycznie.
     */
    @Transactional(readOnly = true)
    public List<Article> articles(UUID storeId, PeriodSalesRequest request) {
        check(request);
        String parent = request.parent() == null ? "" : request.parent().trim();
        if (ALL_PARENT.equals(parent)) {
            return compute(storeId, request).articles().stream().sorted(BY_NAME).map(PeriodSalesService::article)
                    .toList();
        }
        boolean unassigned = UNASSIGNED_PARENT.equals(parent);
        if (!unassigned && !parent.matches("\\d{" + SUBFAMILY_LENGTH + "}")) {
            throw ApiException.badRequest("Podaj podrodzinę do rozwinięcia");
        }
        sales.tuneForReport();
        List<ArticleSales> found = unassigned ? sales.sumArticles(storeId, request.from(), request.to())
                : sales.sumGroupArticles(storeId, request.from(), request.to(), parent);
        String key = unassigned ? UNASSIGNED : parent;
        List<ArticleSales> chosen = filtered(storeId, found.stream()
                .filter(article -> subfamilyOf(article).equals(key)).toList(), request);
        return chosen.stream().sorted(BY_SALE).map(PeriodSalesService::article).toList();
    }

    /** Sumy każdego okresu podziału na ekranie (ten sam podział i filtry co wydruk). Bez podziału pusta lista. */
    @Transactional(readOnly = true)
    public List<PeriodSalesSlice> periods(UUID storeId, PeriodSalesRequest request) {
        check(request);
        List<Slice> slices = slices(request);
        if (slices.getFirst().label() == null) {
            return List.of();
        }
        return slices.stream().map(slice -> {
            PeriodSalesReport part = compute(storeId, request.withRange(slice.from(), slice.to())).report();
            return new PeriodSalesSlice(slice.label(), slice.from(), slice.to(), part.articleCount(), part.total());
        }).toList();
    }

    @Transactional(readOnly = true)
    public ExportFile pdf(UUID storeId, PeriodSalesRequest request, UUID userId) {
        Computed computed = compute(storeId, request);
        if (computed.articles().isEmpty()) {
            throw ApiException.badRequest("Brak sprzedaży do wydruku");
        }
        PeriodSalesDepth depth = depthOf(request);
        List<Section> sections = sections(storeId, request, computed, depth);
        Store store = stores.findById(storeId).orElseThrow();
        String printedBy = userId != null ? users.findById(userId).map(AppUser::getDisplayName).orElse(null) : null;
        byte[] content = reportPdf.pdf(store.getNumber(), store.getName(), computed.report(), depth, sections,
                PeriodSlices.describe(request.breakdown(), request.weekStart()),
                filterNotes(storeId, request, computed.names()), printedBy);
        return new ExportFile("sprzedaz-" + store.getNumber() + "-" + request.from() + "-" + request.to() + ".pdf",
                "application/pdf", content);
    }

    /**
     * Excel: te same wiersze co wydruk do wybranego poziomu, kwoty jako liczby. Z podziałem pierwsza kolumna to okres,
     * a każdy okres ma swoje wiersze i „Razem”, żeby dało się je filtrować i zestawiać w Excelu.
     */
    @Transactional(readOnly = true)
    public ExportFile xlsx(UUID storeId, PeriodSalesRequest request) {
        Computed computed = compute(storeId, request);
        if (computed.articles().isEmpty()) {
            throw ApiException.badRequest("Brak sprzedaży do eksportu");
        }
        PeriodSalesDepth depth = depthOf(request);
        List<Section> sections = sections(storeId, request, computed, depth);
        boolean split = sections.getFirst().title() != null;
        List<Row> rows = new ArrayList<>();
        for (Section section : sections) {
            if (section.report().articleCount() == 0) {
                continue;
            }
            List<Row> sectionRows = sectionRows(section, depth);
            sectionRows.forEach(row -> rows.add(split ? withPeriod(section.title(), row) : row));
        }
        if (split) {
            PeriodSalesReport report = computed.report();
            rows.add(withPeriod(Cell.bold("Cały okres"), figuresRow(Cell.bold("Razem"), null, Cell.bold("Razem"),
                    null, null, null, report.total(), report.total().saleValueGross(), true)));
        }
        Store store = stores.findById(storeId).orElseThrow();
        List<Row> intro = new ArrayList<>();
        intro.add(Row.of(Cell.bold("Sprzedaż za okres · sklep " + store.getNumber() + " · " + request.from() + " – "
                + request.to() + " · artykułów: " + computed.report().articleCount())));
        List<String> notes = filterNotes(storeId, request, computed.names());
        String breakdown = PeriodSlices.describe(request.breakdown(), request.weekStart());
        intro.add(Row.of((breakdown != null ? "Podział: " + breakdown + ", udział w okresie. " : "")
                + "Marża od sprzedaży brutto, zakup w cenach FIFO. "
                + (notes.isEmpty() ? "Cała sprzedaż sklepu." : "Filtry: " + String.join(" · ", notes))));
        List<Column> columns = split ? PERIOD_XLSX_COLUMNS : XLSX_COLUMNS;
        byte[] content = xlsx.writeRows("Sprzedaż", intro, columns, rows);
        return new ExportFile("sprzedaz-" + store.getNumber() + "-" + request.from() + "-" + request.to() + ".xlsx",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", content);
    }

    private static PeriodSalesDepth depthOf(PeriodSalesRequest request) {
        return request.depth() == null ? PeriodSalesDepth.FAMILY : request.depth();
    }

    /**
     * Bez podziału jedna sekcja z policzonego raportu, z podziałem każdy okres liczony osobno z tymi samymi filtrami.
     * Za dużo okresów (np. dni z kilku lat) to błąd, bo każdy okres to osobne zapytanie i kilka stron wydruku.
     */
    private List<Section> sections(UUID storeId, PeriodSalesRequest request, Computed computed,
            PeriodSalesDepth depth) {
        List<Slice> slices = slices(request);
        if (slices.getFirst().label() == null) {
            return List.of(new Section(null, computed.report(), articlesBySubfamily(computed, depth)));
        }
        List<Section> sections = new ArrayList<>();
        for (Slice slice : slices) {
            Computed part = compute(storeId, request.withRange(slice.from(), slice.to()));
            sections.add(new Section(slice.label(), part.report(), articlesBySubfamily(part, depth)));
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

    private static Map<String, List<Article>> articlesBySubfamily(Computed computed, PeriodSalesDepth depth) {
        Map<String, List<Article>> articles = new HashMap<>();
        if (depth == PeriodSalesDepth.ARTICLE) {
            articles.put(ALL_ARTICLES, computed.articles().stream().sorted(BY_NAME).map(PeriodSalesService::article)
                    .toList());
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
            rows.add(figuresRow(Cell.bold("Razem"), null, Cell.bold("Razem"), null, null, null, report.total(), total,
                    true));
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
        rows.add(figuresRow(Cell.bold("Razem"), null, Cell.bold("Razem"), null, null, null, report.total(), total,
                true));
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
                node.figures(), total, bold);
    }

    private static void articleRows(List<Row> rows, List<Article> articles, BigDecimal total) {
        if (articles == null) {
            return;
        }
        for (Article article : articles) {
            rows.add(figuresRow("Artykuł", null, article.name() != null ? article.name() : "Brak w kartotece",
                    article.itm8().replaceFirst("^0+", ""), article.ean(), article.brand(), article.figures(), total,
                    false));
        }
    }

    private static Row figuresRow(Object level, Object code, Object name, Object itm8, Object ean, Object brand,
            Figures figures, BigDecimal total, boolean bold) {
        return Row.of(level, code, name, itm8, ean, brand, bold ? Cell.bold(figures.quantity()) : figures.quantity(),
                money(figures.costValue(), bold), money(figures.saleValueNet(), bold),
                money(figures.saleValueGross(), bold), money(figures.marginValue(), bold), figures.marginPercent(),
                Percent.of(figures.saleValueGross(), total));
    }

    private static Cell money(BigDecimal value, boolean bold) {
        return bold ? Cell.boldMoney(value) : Cell.money(value);
    }

    private Computed compute(UUID storeId, PeriodSalesRequest request) {
        check(request);
        sales.tuneForReport();
        List<String> codes = present(request.nomenclatures());
        List<ArticleSales> inNomenclature = sales.sumArticles(storeId, request.from(), request.to()).stream()
                .filter(article -> codes.isEmpty() || (article.getSubfamilyCode() != null
                        && codes.stream().anyMatch(article.getSubfamilyCode()::startsWith)))
                .toList();
        Map<String, Integer> brandCounts = new TreeMap<>();
        inNomenclature.stream().map(article -> TopSalesService.brandKey(article.getBrand()))
                .filter(key -> !key.isEmpty()).forEach(key -> brandCounts.merge(key, 1, Integer::sum));
        List<Brand> brands = brandCounts.entrySet().stream()
                .map(entry -> new Brand(entry.getKey(), entry.getValue())).toList();
        List<ArticleSales> articles = filtered(storeId, inNomenclature, request);

        Map<String, String> names = nomenclatures.findAllByStore(storeId).stream()
                .collect(Collectors.toMap(Nomenclature::getCode, Nomenclature::getName, (first, second) -> first));
        Map<String, List<ArticleSales>> bySubfamily = new TreeMap<>(CODE_ORDER);
        articles.forEach(article -> bySubfamily.computeIfAbsent(subfamilyOf(article), code -> new ArrayList<>())
                .add(article));
        Map<String, Map<String, Map<String, List<ArticleSales>>>> tree = new TreeMap<>(CODE_ORDER);
        bySubfamily.forEach((subfamily, group) -> {
            String region = subfamily.isEmpty() ? UNASSIGNED : subfamily.substring(0, 2);
            String family = subfamily.isEmpty() ? UNASSIGNED : subfamily.substring(0, 4);
            tree.computeIfAbsent(region, code -> new TreeMap<>(CODE_ORDER))
                    .computeIfAbsent(family, code -> new TreeMap<>(CODE_ORDER)).put(subfamily, group);
        });
        List<Node> regions = new ArrayList<>();
        tree.forEach((region, families) -> {
            if (region.isEmpty()) {
                List<ArticleSales> all = families.values().stream().flatMap(map -> map.values().stream())
                        .flatMap(List::stream).toList();
                regions.add(new Node(UNASSIGNED, null, "REGION", figures(all), all.size(), List.of()));
                return;
            }
            List<Node> familyNodes = new ArrayList<>();
            List<ArticleSales> inRegion = new ArrayList<>();
            families.forEach((family, subfamilies) -> {
                List<Node> subfamilyNodes = new ArrayList<>();
                List<ArticleSales> inFamily = new ArrayList<>();
                subfamilies.forEach((subfamily, group) -> {
                    subfamilyNodes.add(new Node(subfamily, names.get(subfamily), "SUBFAMILY", figures(group),
                            group.size(), List.of()));
                    inFamily.addAll(group);
                });
                familyNodes.add(new Node(family, names.get(family), "FAMILY", figures(inFamily), inFamily.size(),
                        subfamilyNodes));
                inRegion.addAll(inFamily);
            });
            regions.add(new Node(region, names.get(region), "REGION", figures(inRegion), inRegion.size(),
                    familyNodes));
        });
        PeriodSalesReport report = new PeriodSalesReport(request.from(), request.to(), figures(articles),
                articles.size(), brands, regions);
        return new Computed(report, articles, names);
    }

    /** Filtry marki, dostawcy i wyszukiwania; nomenklatura jest sprawdzana osobno. */
    private List<ArticleSales> filtered(UUID storeId, List<ArticleSales> articles, PeriodSalesRequest request) {
        Set<String> brands = present(request.brands()).stream().map(TopSalesService::brandKey)
                .filter(key -> !key.isEmpty()).collect(Collectors.toSet());
        List<String> words = request.query() == null ? List.of()
                : List.of(normalize(request.query()).split("\\s+")).stream().filter(word -> !word.isEmpty()).toList();
        List<ArticleSales> result = articles.stream()
                .filter(article -> brands.isEmpty() || brands.contains(TopSalesService.brandKey(article.getBrand())))
                .filter(article -> words.isEmpty() || matches(article, words))
                .toList();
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

    private static Article article(ArticleSales article) {
        return new Article(article.getItm8(), article.getEan(), article.getName(), article.getBrand(),
                figures(List.of(article)));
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

    private record Computed(PeriodSalesReport report, List<ArticleSales> articles, Map<String, String> names) {
    }
}
