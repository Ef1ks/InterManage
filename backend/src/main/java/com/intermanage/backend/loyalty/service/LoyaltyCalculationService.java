package com.intermanage.backend.loyalty.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.ReportPeriod;
import com.intermanage.backend.common.component.ReportText;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentImportRepository;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.document.repository.DocumentLineRepository.SupplierPurchase;
import com.intermanage.backend.loyalty.component.LoyaltyLayout;
import com.intermanage.backend.loyalty.dto.LoyaltyStatus;
import com.intermanage.backend.loyalty.dto.LoyaltyStatus.Kind;
import com.intermanage.backend.loyalty.dto.LoyaltyStatus.Line;
import com.intermanage.backend.loyalty.dto.ParsedLoyaltyReport;
import com.intermanage.backend.loyalty.entity.LoyaltyCategoryTarget;
import com.intermanage.backend.loyalty.entity.LoyaltyReport;
import com.intermanage.backend.loyalty.entity.LoyaltyReportLine;
import com.intermanage.backend.loyalty.repository.LoyaltyCategoryTargetRepository;
import com.intermanage.backend.loyalty.repository.LoyaltyReportRepository;
import com.intermanage.backend.sales.entity.TurnoverCategory;
import com.intermanage.backend.sales.entity.TurnoverRule;
import com.intermanage.backend.sales.repository.DddSupplierNipRepository;
import com.intermanage.backend.sales.repository.SaleRepository;
import com.intermanage.backend.sales.repository.SalesImportRepository;
import com.intermanage.backend.sales.repository.TurnoverCategoryRepository;
import com.intermanage.backend.sales.service.TurnoverRuleService;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;
import com.intermanage.backend.supplier.service.SupplierNipChangeService;

/**
 * Wierność sklepu liczona na bieżąco z naszych danych, w układzie raportu portalu ({@link LoyaltyLayout}); ustalenia
 * z użytkownikiem z 10.12.2026, sprawdzone na sklepie 10023 wobec raportu z portalu za 1.01-7.12.2026:
 * <ul>
 * <li>obrót z bazą = zakup netto z przyjęć PZ od dostawców {@link #BASE_CODES}: 538, 88110 i 16538 (refaktury bazy;
 * portal ma je w bazie, np. mięso 24, drób 46, ciastka 35),</li>
 * <li>obrót z dostawcami DDD (dostawcy z NIP-em z szablonu pliku obrotów, jak w „Uzupełnij plik obrotów”: przyjęcia
 * PZ i korekty PK, WZ, NB ze znakiem) w dwóch wersjach: po nomenklaturze linii i po kategoriach pliku obrotów
 * (zapamiętana odpowiedź albo jedyna pasująca kategoria, kategoria → wiersz wierności z jej kodów albo z wyboru
 * sklepu, kolumny „nieliczone do wierności” pomijane),</li>
 * <li>obrót wg FIFO = koszt sprzedaży z raportów sprzedaży,</li>
 * <li>wskaźnik = (baza + DDD) / FIFO, dla departamentu i całości z sum.</li>
 * </ul>
 * Zakup i sprzedaż przypisujemy do rejonu po nomenklaturze (linii dokumentu, artykułu z kartoteki). Przyjęcia
 * oznaczone jako błąd się nie liczą. Rodzin wyłączonych w 2022 nie odejmujemy: portal ich już nie wyłącza (higiena 04
 * zgadza się z portalem tylko z nimi).
 */
@Service
public class LoyaltyCalculationService {

    static final Set<String> BASE_CODES = Set.of("538", "88110", "16538");
    private static final Set<DocumentType> BASE_TYPES = Set.of(DocumentType.PZ);
    private static final Set<DocumentType> DDD_TYPES = Set.of(DocumentType.PZ, DocumentType.PK, DocumentType.WZ,
            DocumentType.NB);
    /** Kolumna pliku obrotów, której portal nie liczy do wierności („Parafarmacja - obrót nieliczony do wierności”). */
    private static final String NOT_COUNTED = "nieliczony do wiernosci";

    private final StoreRepository stores;
    private final DocumentLineRepository lines;
    private final DocumentImportRepository documentImports;
    private final SaleRepository sales;
    private final SalesImportRepository salesImports;
    private final SupplierRepository suppliers;
    private final SupplierNipChangeService nipChanges;
    private final DddSupplierNipRepository dddNips;
    private final LoyaltyReportRepository reports;
    private final TurnoverCategoryRepository categories;
    private final TurnoverRuleService rules;
    private final LoyaltyCategoryTargetRepository targets;
    private final AppUserRepository users;

    public LoyaltyCalculationService(StoreRepository stores, DocumentLineRepository lines,
            DocumentImportRepository documentImports, SaleRepository sales, SalesImportRepository salesImports,
            SupplierRepository suppliers, SupplierNipChangeService nipChanges, DddSupplierNipRepository dddNips,
            LoyaltyReportRepository reports, TurnoverCategoryRepository categories, TurnoverRuleService rules,
            LoyaltyCategoryTargetRepository targets, AppUserRepository users) {
        this.stores = stores;
        this.lines = lines;
        this.documentImports = documentImports;
        this.sales = sales;
        this.salesImports = salesImports;
        this.suppliers = suppliers;
        this.nipChanges = nipChanges;
        this.dddNips = dddNips;
        this.reports = reports;
        this.categories = categories;
        this.rules = rules;
        this.targets = targets;
        this.users = users;
    }

    @Transactional(readOnly = true)
    public LoyaltyStatus status(UUID storeId, LocalDate from, LocalDate to) {
        ReportPeriod.check(from, to);
        Store store = stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
        Map<String, String> rowOfRegion = rowOfRegion();

        // Dostawcy DDD: NIP-y z szablonu obrotów tego sklepu, a bez niego z szablonów innych sklepów. Kod dostawcy →
        // NIP z szablonu (dostawca po zmianie NIP-u liczy się pod NIP-em z szablonu, jak w pliku obrotów).
        Set<String> ddd = new HashSet<>(dddNips.findNips(storeId));
        boolean fromOtherStores = ddd.isEmpty();
        if (fromOtherStores) {
            ddd.addAll(dddNips.findAllNips());
        }
        Map<String, Set<String>> linked = nipChanges.linkedNips(storeId);
        Map<String, String> dddNipByCode = new HashMap<>();
        Map<String, String> nameByCode = new HashMap<>();
        for (Supplier supplier : suppliers.findImported(storeId)) {
            String nip = digits(supplier.getNip());
            String code = code(supplier.getCode());
            if (nip == null || code == null || BASE_CODES.contains(code)) {
                continue;
            }
            String inTemplate = ddd.contains(nip) ? nip
                    : linked.getOrDefault(nip, Set.of()).stream().filter(ddd::contains).sorted().findFirst()
                            .orElse(null);
            if (inTemplate != null) {
                dddNipByCode.put(code, inTemplate);
                nameByCode.put(code, supplier.getName());
            }
        }

        LocalDateTime start = from.atStartOfDay();
        LocalDateTime end = to.plusDays(1).atStartOfDay();
        Map<String, BigDecimal> base = new HashMap<>();
        for (SupplierPurchase row : lines.sumPurchaseBySupplierAndNomenclature(storeId, BASE_TYPES, start, end)) {
            if (BASE_CODES.contains(code(row.getSupplierCode()))) {
                add(base, rowOfRegion.get(region(row.getNomenclatureCode())), row.getPurchaseValue());
            }
        }

        CategoryAllocation allocation = new CategoryAllocation(storeId, rowOfRegion);
        Map<String, BigDecimal> dddByNomenclature = new HashMap<>();
        for (SupplierPurchase row : lines.sumPurchaseBySupplierAndNomenclature(storeId, DDD_TYPES, start, end)) {
            String region = region(row.getNomenclatureCode());
            String nip = dddNipByCode.get(code(row.getSupplierCode()));
            if (nip == null) {
                continue;
            }
            add(dddByNomenclature, rowOfRegion.get(region), row.getPurchaseValue());
            allocation.add(nip, nameByCode.get(code(row.getSupplierCode())), row.getNomenclatureCode(), row.getPurchaseValue());
        }

        Map<String, BigDecimal> fifo = new HashMap<>();
        sales.tuneForReport();
        sales.sumByRegion(storeId, from, to).forEach(row -> add(fifo, rowOfRegion.get(row.getRegionCode()),
                row.getCostValue()));

        // Raport z portalu za ten sam okres: do porównania.
        LoyaltyReport official = reports.findByStoreIdAndPeriodFromAndPeriodToAndReplacedAtIsNull(storeId, from, to)
                .orElse(null);
        Map<String, BigDecimal> officialIndex = new HashMap<>();
        if (official != null) {
            for (LoyaltyReportLine line : official.getLines()) {
                officialIndex.put(line.getKind() == ParsedLoyaltyReport.Kind.REGION ? "R:" + line.getCode()
                        : "D:" + ReportText.normalize(line.getName()), line.getLoyaltyIndex());
            }
        }

        List<Line> result = new ArrayList<>();
        Sums total = new Sums();
        for (LoyaltyLayout.Department department : LoyaltyLayout.DEPARTMENTS) {
            Sums departmentSums = new Sums();
            for (LoyaltyLayout.Region region : department.regions()) {
                Sums sums = new Sums();
                sums.add(base.get(region.code()), dddByNomenclature.get(region.code()),
                        allocation.byRow.get(region.code()), fifo.get(region.code()));
                departmentSums.add(sums);
                result.add(sums.line(Kind.REGION, region.code(), region.name(), department.name(),
                        officialIndex.get("R:" + region.code())));
            }
            total.add(departmentSums);
            result.add(departmentSums.line(Kind.DEPARTMENT, null, department.name(), department.name(),
                    officialIndex.get("D:" + ReportText.normalize(department.name()))));
        }
        result.add(total.line(Kind.TOTAL, null, "Razem", null, null));

        return new LoyaltyStatus(store.getNumber(), from, to, sales.findCoverage(storeId).getLastDate(),
                documentImports.findLastPeriodTo(storeId).orElse(null),
                salesImports.findLastReportGeneratedAt(storeId).orElse(null),
                documentImports.findNewestReportGeneratedAt(storeId).orElse(null), ddd.size(),
                fromOtherStores && !ddd.isEmpty(), dddNips.findLastMonth(storeId).orElse(null),
                official == null ? null : official.getPeriodTo(), List.copyOf(result), allocation.categories(),
                allocation.questions(), money(allocation.uncategorized), targets());
    }

    /** Wiersz wierności dla kategorii pliku obrotów w sklepie; {@code regionCode} puste = nie liczyć. */
    @Transactional
    public void setTarget(UUID storeId, UUID categoryId, String regionCode, UUID userId) {
        TurnoverCategory category = categories.findById(categoryId).filter(found -> found.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono kategorii"));
        String code = regionCode == null || regionCode.isBlank() ? null : regionCode.strip();
        if (code != null && targets().stream().noneMatch(target -> target.code().equals(code))) {
            throw ApiException.badRequest("Nieznany wiersz wierności: " + code);
        }
        LoyaltyCategoryTarget target = targets.findById(new LoyaltyCategoryTarget.Key(storeId, category.getId()))
                .orElseGet(() -> new LoyaltyCategoryTarget(storeId, category.getId()));
        target.set(code, users.getReferenceById(userId));
        targets.save(target);
    }

    private static List<LoyaltyStatus.Target> targets() {
        List<LoyaltyStatus.Target> list = new ArrayList<>();
        LoyaltyLayout.DEPARTMENTS.forEach(department -> department.regions()
                .forEach(region -> list.add(new LoyaltyStatus.Target(region.code(), region.name()))));
        return list;
    }

    /** Rejon nomenklatury (2 cyfry) → kod wiersza wierności; rejony spoza układu nie mają wiersza. */
    private static Map<String, String> rowOfRegion() {
        Map<String, String> rows = new HashMap<>();
        LoyaltyLayout.DEPARTMENTS.forEach(department -> department.regions()
                .forEach(region -> region.regionCodes().forEach(code -> rows.put(code, region.code()))));
        return rows;
    }

    /**
     * Wersja z kategoriami: zakup dostawcy DDD w nomenklaturze trafia do kategorii pliku obrotów jak w „Uzupełnij plik
     * obrotów” (zapamiętana odpowiedź dla NIP-u i kodu, inaczej jedyna kategoria z najdłuższym pasującym kodem), a
     * kategoria do wiersza wierności (wybór sklepu, inaczej jedyny wiersz z kodów kategorii). Kod w kilku kategoriach
     * bez odpowiedzi to pytanie, kategoria bez jednego wiersza czeka na wybór, a zakup bez kategorii się nie liczy.
     */
    private final class CategoryAllocation {

        private final Map<String, String> rowOfRegion;
        private final Map<String, List<TurnoverCategory>> byCode = new HashMap<>();
        private final Map<String, Map<String, TurnoverRule>> answers;
        private final Map<UUID, LoyaltyCategoryTarget> chosen = new HashMap<>();
        private final Map<UUID, TurnoverCategory> byId = new LinkedHashMap<>();
        private final Map<UUID, BigDecimal> categoryAmounts = new HashMap<>();
        private final Map<String, QuestionSum> questions = new LinkedHashMap<>();
        final Map<String, BigDecimal> byRow = new HashMap<>();
        BigDecimal uncategorized = BigDecimal.ZERO;

        CategoryAllocation(UUID storeId, Map<String, String> rowOfRegion) {
            this.rowOfRegion = rowOfRegion;
            for (TurnoverCategory category : categories.findActive()) {
                byId.put(category.getId(), category);
                for (String code : category.getNomenclatureCodes()) {
                    byCode.computeIfAbsent(code.replaceAll("\\s", ""), ignored -> new ArrayList<>()).add(category);
                }
            }
            answers = rules.byNip();
            targets.findByStore(storeId).forEach(target -> chosen.put(target.getId().categoryId(), target));
        }

        void add(String nip, String supplierName, String nomenclature, BigDecimal value) {
            String code = nomenclature == null ? "" : nomenclature.replaceAll("\\s", "");
            String matched = null;
            List<TurnoverCategory> found = List.of();
            for (int length = Math.min(6, code.length() - code.length() % 2); length >= 2; length -= 2) {
                List<TurnoverCategory> at = byCode.getOrDefault(code.substring(0, length), List.of());
                if (!at.isEmpty()) {
                    matched = code.substring(0, length);
                    found = at;
                    break;
                }
            }
            String key = matched != null ? matched : code.length() >= 2 ? code.substring(0, 2) : "";
            TurnoverRule answer = answers.getOrDefault(nip, Map.of()).get(key);
            TurnoverCategory category;
            if (answer != null) {
                category = answer.getCategory();
                if (category == null || category.getDeletedAt() != null) {
                    return;
                }
            } else if (found.isEmpty()) {
                uncategorized = uncategorized.add(value);
                return;
            } else if (found.size() == 1) {
                category = found.getFirst();
            } else {
                List<TurnoverCategory> options = found;
                questions.computeIfAbsent(nip + "|" + key, ignored -> new QuestionSum(nip, supplierName, key,
                        options)).amount(value);
                return;
            }
            categoryAmounts.merge(category.getId(), value, BigDecimal::add);
            String row = row(category);
            if (row != null) {
                LoyaltyCalculationService.add(byRow, row, value);
            }
        }

        /** Wiersz wierności kategorii; {@code null} = nie liczy się albo czeka na wybór sklepu. */
        private String row(TurnoverCategory category) {
            LoyaltyCategoryTarget target = chosen.get(category.getId());
            if (target != null) {
                return target.getRegionCode();
            }
            if (ReportText.normalize(category.getName()).contains(NOT_COUNTED)) {
                return null;
            }
            Set<String> rows = suggestions(category);
            return rows.size() == 1 ? rows.iterator().next() : null;
        }

        private Set<String> suggestions(TurnoverCategory category) {
            Set<String> rows = new LinkedHashSet<>();
            for (String code : category.getNomenclatureCodes()) {
                String plain = code.replaceAll("\\s", "");
                String row = plain.length() >= 2 ? rowOfRegion.get(plain.substring(0, 2)) : null;
                if (row != null) {
                    rows.add(row);
                }
            }
            return rows;
        }

        List<LoyaltyStatus.Category> categories() {
            return categoryAmounts.entrySet().stream()
                    .map(entry -> {
                        TurnoverCategory category = byId.get(entry.getKey());
                        LoyaltyCategoryTarget target = chosen.get(category.getId());
                        Set<String> rows = suggestions(category);
                        boolean notCounted = ReportText.normalize(category.getName()).contains(NOT_COUNTED);
                        boolean needsSetting = target == null && !notCounted && rows.size() != 1;
                        return new LoyaltyStatus.Category(category.getId(), category.getName(),
                                money(entry.getValue()), row(category), target != null, needsSetting,
                                List.copyOf(rows));
                    })
                    .sorted(Comparator.comparing(LoyaltyStatus.Category::needsSetting).reversed()
                            .thenComparing(LoyaltyStatus.Category::name, String.CASE_INSENSITIVE_ORDER))
                    .toList();
        }

        List<LoyaltyStatus.Question> questions() {
            return questions.values().stream()
                    .map(question -> new LoyaltyStatus.Question(question.nip, question.supplierName, question.code,
                            money(question.amount), question.options.stream()
                                    .map(option -> new LoyaltyStatus.Option(option.getId(), option.getName()))
                                    .toList()))
                    .sorted(Comparator.comparing(LoyaltyStatus.Question::amount).reversed())
                    .toList();
        }
    }

    private static final class QuestionSum {
        private final String nip;
        private final String supplierName;
        private final String code;
        private final List<TurnoverCategory> options;
        private BigDecimal amount = BigDecimal.ZERO;

        QuestionSum(String nip, String supplierName, String code, List<TurnoverCategory> options) {
            this.nip = nip;
            this.supplierName = supplierName;
            this.code = code;
            this.options = options;
        }

        void amount(BigDecimal value) {
            amount = amount.add(value);
        }
    }

    private static final class Sums {
        private BigDecimal base = BigDecimal.ZERO;
        private BigDecimal ddd = BigDecimal.ZERO;
        private BigDecimal dddByCategory = BigDecimal.ZERO;
        private BigDecimal fifo = BigDecimal.ZERO;

        void add(BigDecimal base, BigDecimal ddd, BigDecimal dddByCategory, BigDecimal fifo) {
            this.base = this.base.add(zero(base));
            this.ddd = this.ddd.add(zero(ddd));
            this.dddByCategory = this.dddByCategory.add(zero(dddByCategory));
            this.fifo = this.fifo.add(zero(fifo));
        }

        void add(Sums other) {
            add(other.base, other.ddd, other.dddByCategory, other.fifo);
        }

        Line line(Kind kind, String code, String name, String department, BigDecimal official) {
            return new Line(kind, code, name, department, money(base), money(ddd), money(dddByCategory),
                    money(fifo), index(base.add(ddd)), index(base.add(dddByCategory)), official);
        }

        private BigDecimal index(BigDecimal purchase) {
            return fifo.signum() <= 0 ? null : purchase.divide(fifo, 6, RoundingMode.HALF_UP);
        }
    }

    private static void add(Map<String, BigDecimal> sums, String row, BigDecimal value) {
        if (row != null && value != null) {
            sums.merge(row, value, BigDecimal::add);
        }
    }

    private static BigDecimal zero(BigDecimal value) {
        return value == null ? BigDecimal.ZERO : value;
    }

    private static BigDecimal money(BigDecimal value) {
        return zero(value).setScale(2, RoundingMode.HALF_UP);
    }

    /** Rejon nomenklatury: dwie pierwsze cyfry kodu; bez nomenklatury = pusty (nie wchodzi do wierności). */
    private static String region(String nomenclature) {
        if (nomenclature == null) {
            return "";
        }
        String code = nomenclature.replaceAll("\\s", "");
        return code.length() >= 2 ? code.substring(0, 2) : "";
    }

    /** Kod dostawcy bez zer wiodących (dokumenty i lista dostawców bywają z zerami i bez). */
    private static String code(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        return value.strip().replaceFirst("^0+(?=.)", "");
    }

    private static String digits(String nip) {
        if (nip == null) {
            return null;
        }
        String digits = nip.replaceAll("\\D", "");
        return digits.length() == 10 ? digits : null;
    }
}
