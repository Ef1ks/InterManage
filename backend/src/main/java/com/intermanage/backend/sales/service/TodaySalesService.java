package com.intermanage.backend.sales.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.service.StoreAgentFeatureService;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.market.dto.HourlySalesReport;
import com.intermanage.backend.market.service.MarketAnalysisService;
import com.intermanage.backend.nomenclature.entity.Nomenclature;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.sales.dto.SalesReportBatch;
import com.intermanage.backend.sales.dto.TodayPanel;
import com.intermanage.backend.sales.dto.TodaySalesReport;
import com.intermanage.backend.sales.dto.TodaySalesReport.Line;
import com.intermanage.backend.sales.entity.TodaySales;
import com.intermanage.backend.sales.repository.TodaySalesRepository;
import com.intermanage.backend.sales.repository.TodaySalesRepository.SubfamilySales;

/** Sprzedaż trwającego dnia: ostatni odczyt z Mercalys (po nomenklaturze) i panel „Dzisiaj” z obrotem z kas. */
@Service
public class TodaySalesService {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final int PANEL_DEPARTMENTS = 5;

    private final TodaySalesRepository today;
    private final NomenclatureRepository nomenclatures;
    private final MarketAnalysisService tills;
    private final StoreAgentFeatureService features;

    public TodaySalesService(TodaySalesRepository today, NomenclatureRepository nomenclatures,
            MarketAnalysisService tills, StoreAgentFeatureService features) {
        this.today = today;
        this.nomenclatures = nomenclatures;
        this.tills = tills;
        this.features = features;
    }

    // --- Zapis ---

    /** Sprzedaż niepełnego dnia zbierana z paczek raportu; artykuł pod kilkoma EAN-ami to jedna pozycja. */
    public static final class Day {

        private record Sums(BigDecimal quantity, BigDecimal cost, BigDecimal gross, BigDecimal margin) {
            Sums plus(Sums other) {
                return new Sums(quantity.add(other.quantity), cost.add(other.cost), gross.add(other.gross),
                        margin.add(other.margin));
            }
        }

        private final Map<String, Sums> articles = new HashMap<>();

        void add(SalesReportBatch batch, LocalDate day) {
            for (int i = 0; i < batch.size(); i++) {
                if (batch.dates()[i].equals(day)) {
                    articles.merge(batch.itm8s()[i], new Sums(batch.quantities()[i], batch.costValues()[i],
                            batch.saleValuesGross()[i], batch.marginValues()[i]), Sums::plus);
                }
            }
        }

        boolean isEmpty() {
            return articles.isEmpty();
        }

        private <T> List<T> column(Collection<Sums> rows, Function<Sums, T> value) {
            return rows.stream().map(value).toList();
        }
    }

    /** Nowszy odczyt zastępuje poprzedni; starszy plik niczego nie zmienia ({@code false}). W transakcji importu. */
    @Transactional
    public boolean save(UUID storeId, LocalDate day, LocalDateTime generatedAt, Day sales) {
        LocalDateTime at = generatedAt == null ? LocalDateTime.now(StoreTime.ZONE) : generatedAt;
        TodaySales known = today.findById(storeId).orElse(null);
        if (sales.isEmpty() || known != null && (known.getDay().isAfter(day)
                || known.getDay().equals(day) && !known.getGeneratedAt().isBefore(at))) {
            return false;
        }
        TodaySales read = known == null ? new TodaySales(storeId) : known;
        read.read(day, at);
        today.saveAndFlush(read);
        today.deleteLines(storeId);
        List<String> itm8s = List.copyOf(sales.articles.keySet());
        List<Day.Sums> rows = itm8s.stream().map(sales.articles::get).toList();
        today.insertLines(storeId, itm8s.toArray(String[]::new), array(sales.column(rows, Day.Sums::quantity)),
                array(sales.column(rows, Day.Sums::cost)), array(sales.column(rows, Day.Sums::gross)),
                array(sales.column(rows, Day.Sums::margin)));
        return true;
    }

    private static BigDecimal[] array(List<BigDecimal> values) {
        return values.toArray(BigDecimal[]::new);
    }

    // --- Raport ---

    @Transactional(readOnly = true)
    public TodaySalesReport report(UUID storeId) {
        TodaySales read = today.findById(storeId).orElse(null);
        if (read == null) {
            return new TodaySalesReport(null, null, null, false, null, List.of());
        }
        LocalDate previousDay = read.getDay().minusWeeks(1);
        List<SubfamilySales> rows = today.sumBySubfamily(storeId, previousDay);
        Totals totals = Totals.of(rows);
        Map<String, String> names = nomenclatures.findAllByStore(storeId).stream()
                .collect(Collectors.toMap(Nomenclature::getCode, Nomenclature::getName, (first, second) -> first));
        return new TodaySalesReport(read.getDay(), read.getGeneratedAt(), previousDay, totals.compared(),
                line("", null, rows, totals, List.of()), level(rows, 2, totals, names));
    }

    /** Poziom nomenklatury: 2 cyfry kodu rejon, 4 rodzina, 6 podrodzina. Bez nomenklatury na końcu, bez poziomów. */
    private static List<Line> level(List<SubfamilySales> rows, int length, Totals totals, Map<String, String> names) {
        Map<String, List<SubfamilySales>> groups = rows.stream().collect(Collectors.groupingBy(
                row -> row.getCode().length() <= length ? row.getCode() : row.getCode().substring(0, length),
                () -> new TreeMap<>(Comparator.comparing(String::isEmpty).thenComparing(Comparator.naturalOrder())),
                Collectors.toList()));
        List<Line> lines = new ArrayList<>();
        groups.forEach((code, group) -> {
            boolean deeper = group.stream().anyMatch(row -> row.getCode().length() > length);
            lines.add(line(code, names.get(code), group, totals,
                    deeper ? level(group, length + 2, totals, names) : List.of()));
        });
        return lines;
    }

    @Transactional(readOnly = true)
    public List<TodaySalesReport.Article> articles(UUID storeId, String code) {
        TodaySales read = today.findById(storeId).orElse(null);
        if (read == null) {
            return List.of();
        }
        LocalDate previousDay = read.getDay().minusWeeks(1);
        Totals totals = Totals.of(today.sumBySubfamily(storeId, previousDay));
        return today.findArticles(storeId, code, previousDay).stream()
                .map(row -> new TodaySalesReport.Article(row.getItm8(), row.getEan(), row.getName(), row.getQuantity(),
                        row.getGross(), row.getMargin(), percent(row.getMargin(), row.getGross()),
                        percent(row.getGross(), totals.gross()), row.getPreviousGross(),
                        totals.compared() ? percent(row.getPreviousGross(), totals.previousGross()) : null))
                .toList();
    }

    private record Totals(BigDecimal gross, BigDecimal previousGross) {

        static Totals of(List<SubfamilySales> rows) {
            return new Totals(sum(rows, SubfamilySales::getGross), sum(rows, SubfamilySales::getPreviousGross));
        }

        boolean compared() {
            return previousGross.signum() > 0;
        }
    }

    private static Line line(String code, String name, List<SubfamilySales> rows, Totals totals, List<Line> children) {
        BigDecimal gross = sum(rows, SubfamilySales::getGross);
        BigDecimal margin = sum(rows, SubfamilySales::getMargin);
        BigDecimal previous = sum(rows, SubfamilySales::getPreviousGross);
        return new Line(code, name, sum(rows, SubfamilySales::getQuantity), gross, margin, percent(margin, gross),
                percent(gross, totals.gross()), previous,
                totals.compared() ? percent(previous, totals.previousGross()) : null, children);
    }

    private static BigDecimal sum(List<SubfamilySales> rows, Function<SubfamilySales, BigDecimal> value) {
        return rows.stream().map(value).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    /** Procent całości; marża też od brutto, jak w Mercalys. */
    private static BigDecimal percent(BigDecimal part, BigDecimal whole) {
        return whole.signum() == 0 ? null : part.multiply(HUNDRED).divide(whole, 2, RoundingMode.HALF_UP);
    }

    // --- Pulpit ---

    @Transactional(readOnly = true)
    public TodayPanel panel(UUID storeId) {
        LocalDate day = LocalDate.now(StoreTime.ZONE);
        HourlySalesReport hourly = tills.hourly(storeId, day, null);
        TodayPanel.Tills sold = null;
        if (hourly.importedAt() != null) {
            boolean compared = hourly.previousAvailable() && hourly.previousComparable().gross().signum() > 0;
            sold = new TodayPanel.Tills(hourly.importedAt(), hourly.total(), hourly.comparableUntil(),
                    compared ? hourly.comparable() : null, compared ? hourly.previousComparable() : null);
        }
        TodaySalesReport report = report(storeId);
        boolean current = day.equals(report.day());
        List<TodayPanel.Department> departments = !current ? List.of() : report.regions().stream()
                .filter(region -> region.gross().signum() > 0)
                .sorted(Comparator.comparing(Line::gross).reversed()).limit(PANEL_DEPARTMENTS)
                .map(region -> new TodayPanel.Department(region.code(), region.name(), region.gross(), region.share(),
                        region.previousShare())).toList();
        boolean expected = sold != null || current || features.isOn(storeId, AgentFeature.MARKET_REPORTS_MACRO)
                || features.isOn(storeId, AgentFeature.SALES_TODAY_MACRO);
        return new TodayPanel(day, hourly.previousDay(), expected, sold, current ? report.generatedAt() : null,
                departments);
    }
}
