package com.intermanage.backend.sales.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.YearMonth;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Predicate;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.document.repository.DocumentLineRepository;
import com.intermanage.backend.document.repository.DocumentLineRepository.SupplierPurchase;
import com.intermanage.backend.nomenclature.repository.NomenclatureRepository;
import com.intermanage.backend.sales.component.TurnoverCsv;
import com.intermanage.backend.sales.component.TurnoverCsv.SupplierRow;
import com.intermanage.backend.sales.dto.TurnoverFileResult;
import com.intermanage.backend.sales.dto.TurnoverRuleImport;
import com.intermanage.backend.sales.entity.TurnoverCategory;
import com.intermanage.backend.sales.entity.TurnoverRule;
import com.intermanage.backend.sales.entity.TurnoverRuleSource;
import com.intermanage.backend.sales.repository.TurnoverCategoryRepository;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.repository.SupplierRepository;
import com.intermanage.backend.supplier.service.SupplierNipChangeService;

/**
 * Plik obrotów z dostawcami za miesiąc: szablon z portalu (wiersz dostawcy z NIP-em, kolumny kategorii) wraca
 * z zakupem netto sklepu w każdej kategorii. Zakup to linie przyjęć PZ z datą w miesiącu i korekt (błędów sklepu,
 * od dostawcy, do bazy) z datą w miesiącu, ze znakiem: korekta obniża miesiąc, w którym ją wystawiono, także gdy
 * poprawia przyjęcie z wcześniejszego, a suma może wyjść na minus. Przyjęcia oznaczone jako błąd się nie liczą.
 * <p>
 * Dostawca z pliku to dostawcy sklepu z tym NIP-em (wszystkie ich kody). Portal liczy dostawcę w jego kolumnie, nie linie
 * po nomenklaturze (Merkury: cały zakup w „zdrowej żywności”; Sokołów: tylko mięso, bez garmażu), więc zakup dostawcy
 * dzielimy według nomenklatury (kod kategorii z Ustawień albo rejon linii bez kategorii), a o nomenklaturę spoza jego
 * zwykłej kolumny pytamy ({@link TurnoverFileResult.Question}): kolumna albo „nie liczyć”. Odpowiedź zostaje dla pary
 * NIP + kod ({@link TurnoverRuleService}), więc pytanie wraca tylko przy nowej nomenklaturze. Bez pytania liczy się
 * zakup dostawcy, który kupuje w jednej kolumnie, a jego nomenklatura ma tę
 * kolumnę w Ustawieniach (najdłuższy pasujący kod nomenklatury).
 * <p>
 * Zakup z NIP-em bazy ITM ({@link #NOT_SUPPLIERS}, np. „SCAPR DDD16538 BAZA REFAKTURA”) nie trafia do żadnego wiersza:
 * portal ma ten NIP przy dostawcy, któremu nic nie liczy. Dostawca, który zmienił NIP (połączenie w module Dostawcy,
 * {@link SupplierNipChangeService}), liczy się w wierszu NIP-u z pliku, chyba że jego nowy NIP ma w pliku własny wiersz.
 * <p>
 * Poprawny plik z portalu ({@link #learn}) daje odpowiedzi od razu: dla każdego dostawcy szukamy podziału jego nomenklatury
 * na kolumny z kwotami i „nie liczyć”, który daje kwoty z portalu.
 */
@Service
public class TurnoverFileService {

    static final Set<DocumentType> TYPES = Set.of(DocumentType.PZ, DocumentType.PK, DocumentType.WZ, DocumentType.NB);
    /** ITM SCA PR Polska (baza i refaktura DDD): w szablonie stoi przy innym dostawcy, a portal nic mu nie liczy. */
    static final Set<String> NOT_SUPPLIERS = Set.of("7821977018");
    /** Odpowiedź „nie liczyć” w {@code answer=NIP|kod=skip}. */
    public static final String SKIP = "skip";
    /** Najwięcej podziałów nomenklatury sprawdzanych przy nauce z pliku z portalu. */
    private static final long MAX_SPLITS = 1L << 21;

    private final DocumentLineRepository lines;
    private final SupplierRepository suppliers;
    private final TurnoverCategoryRepository categories;
    private final SupplierNipChangeService nipChanges;
    private final TurnoverRuleService rules;
    private final NomenclatureRepository nomenclatures;
    private final DddSupplierService dddSuppliers;

    public TurnoverFileService(DocumentLineRepository lines, SupplierRepository suppliers,
            TurnoverCategoryRepository categories, SupplierNipChangeService nipChanges, TurnoverRuleService rules,
            NomenclatureRepository nomenclatures, DddSupplierService dddSuppliers) {
        this.dddSuppliers = dddSuppliers;
        this.lines = lines;
        this.suppliers = suppliers;
        this.categories = categories;
        this.nipChanges = nipChanges;
        this.rules = rules;
        this.nomenclatures = nomenclatures;
    }

    /** {@code month} pusty = miesiąc z nagłówka pliku. */
    @Transactional(readOnly = true)
    public TurnoverFileResult fill(UUID storeId, MultipartFile file, YearMonth month) {
        return fill(storeId, file, month, Map.of());
    }

    /**
     * {@code answers}: odpowiedzi z okna, jeszcze niezapisane (klucz {@code NIP|kod}, wartość = id kategorii albo
     * {@link #SKIP}); mają pierwszeństwo przed zapisanymi. Pytanie bez odpowiedzi liczy się w podpowiedzi, a wynik ma
     * {@code needsChoice} (plik nie jest gotowy).
     */
    @Transactional(readOnly = true)
    public TurnoverFileResult fill(UUID storeId, MultipartFile file, YearMonth month, Map<String, String> answers) {
        TurnoverCsv csv = TurnoverCsv.parse(TurnoverCategoryService.bytes(file));
        YearMonth period = period(csv, month);
        // Szablon ma wszystkich dostawców DDD sklepu: zapamiętujemy ich NIP-y do wierności.
        dddSuppliers.remember(storeId, csv.suppliers(), period);
        Map<String, Map<String, TurnoverRule>> saved = rules.byNip();
        Columns columns = columns(csv, saved);
        Map<String, Map<String, Segment>> bought = purchases(storeId, csv, period, columns);

        List<SupplierRow> rows = csv.suppliers();
        Map<String, String> names = new HashMap<>();
        rows.forEach(row -> names.putIfAbsent(row.nip(), row.name()));
        Set<String> codes = new HashSet<>();
        bought.values().forEach(segments -> codes.addAll(segments.keySet()));
        Map<String, String> codeNames = new HashMap<>();
        nomenclatures.findByStoreIdAndCodeIn(storeId, codes)
                .forEach(nomenclature -> codeNames.put(nomenclature.getCode(), nomenclature.getName()));

        // NIP -> kategoria -> zakup netto.
        Map<String, Map<TurnoverCategory, BigDecimal>> purchases = new HashMap<>();
        Map<String, BigDecimal> outside = new HashMap<>();
        List<TurnoverFileResult.Question> questions = new ArrayList<>();
        for (Map.Entry<String, Map<String, Segment>> supplier : bought.entrySet()) {
            String nip = supplier.getKey();
            Map<String, TurnoverRule> ofSupplier = saved.getOrDefault(nip, Map.of());
            // Nomenklatura z odpowiedzią: jej kolumna (albo nic); reszta czeka na rozstrzygnięcie niżej.
            Map<String, Target> decided = new HashMap<>();
            for (String code : supplier.getValue().keySet()) {
                String answer = answers.get(nip + "|" + code);
                if (answer != null) {
                    decided.put(code, target(answer, columns));
                } else if (ofSupplier.containsKey(code)) {
                    TurnoverCategory category = ofSupplier.get(code).getCategory();
                    decided.put(code, category == null ? Target.SKIPPED
                            : new Target(columns.columnOf.containsKey(category) ? category : null, false));
                }
            }
            // Zwykłe kolumny dostawcy: z odpowiedzi i z nomenklatury, która wskazuje jedną kolumnę.
            Set<TurnoverCategory> usual = new LinkedHashSet<>();
            decided.values().stream().filter(target -> target.category() != null)
                    .forEach(target -> usual.add(target.category()));
            supplier.getValue().forEach((code, segment) -> {
                if (!decided.containsKey(code) && segment.counts() && segment.defaults.size() == 1) {
                    usual.add(segment.defaults.get(0));
                }
            });

            for (Map.Entry<String, Segment> entry : new TreeMap<>(supplier.getValue()).entrySet()) {
                String code = entry.getKey();
                Segment segment = entry.getValue();
                Target target = decided.get(code);
                if (target == null && segment.counts() && segment.needsQuestion(usual)) {
                    String suggestion = segment.suggestion(usual);
                    if (names.containsKey(nip)) {
                        questions.add(new TurnoverFileResult.Question(nip + "|" + code, nip,
                                names.get(nip) + " (NIP " + nip + ")", code,
                                code.isEmpty() ? "bez nomenklatury" : codeNames.get(code), segment.amount(),
                                usual.stream().sorted(Comparator.comparing(columns.columnOf::get))
                                        .map(TurnoverCategory::getName).toList(),
                                suggestion));
                    }
                    target = suggestion == null ? new Target(null, false) : target(suggestion, columns);
                }
                if (target == null) {
                    // Bez pytania: nomenklatura wskazuje jedną kolumnę albo kwota jest zerowa.
                    target = new Target(segment.defaults.size() == 1 ? segment.defaults.get(0) : null, false);
                }
                if (target.skipped()) {
                    continue;
                }
                if (target.category() != null) {
                    purchases.computeIfAbsent(nip, key -> new HashMap<>()).merge(target.category(), segment.amount,
                            BigDecimal::add);
                } else {
                    outside.merge(nip, segment.amount, BigDecimal::add);
                }
            }
        }

        Set<String> seen = new HashSet<>();
        List<String> missing = new ArrayList<>();
        List<String> duplicates = new ArrayList<>();
        int filled = 0;
        BigDecimal total = BigDecimal.ZERO;
        BigDecimal uncategorized = BigDecimal.ZERO;
        for (SupplierRow row : rows) {
            // Ponownie wgrany plik: kwoty liczymy od nowa.
            csv.categoryColumns().keySet().forEach(column -> csv.set(row.row(), column, null));
            if (!seen.add(row.nip())) {
                duplicates.add(row.name() + " (NIP " + row.nip() + ")");
                continue;
            }
            if (NOT_SUPPLIERS.contains(row.nip())) {
                continue;
            }
            if (!columns.knownNips.contains(row.nip())) {
                missing.add(row.name() + " (NIP " + row.nip() + ")");
                continue;
            }
            Map<TurnoverCategory, BigDecimal> ofSupplier = purchases.getOrDefault(row.nip(), Map.of());
            boolean any = false;
            for (Map.Entry<Integer, TurnoverCategory> column : columns.byColumn.entrySet()) {
                BigDecimal value = ofSupplier.get(column.getValue());
                if (value != null && value.setScale(2, RoundingMode.HALF_UP).signum() != 0) {
                    csv.set(row.row(), column.getKey(), value);
                    total = total.add(value.setScale(2, RoundingMode.HALF_UP));
                    any = true;
                }
            }
            if (any) {
                filled++;
            }
            uncategorized = uncategorized.add(outside.getOrDefault(row.nip(), BigDecimal.ZERO));
        }

        List<TurnoverFileResult.Question> asked = questions.stream()
                .map(question -> question.withAnswer(answers.get(question.key()))).toList();
        boolean needsChoice = asked.stream().anyMatch(question -> question.answer() == null);
        String content = Base64.getEncoder().encodeToString(csv.write());
        return new TurnoverFileResult("im_obroty_" + period + ".csv", content, period.toString(), rows.size(),
                filled, missing, columns.unmapped, duplicates, total, uncategorized.setScale(2, RoundingMode.HALF_UP),
                columns.options(), asked, needsChoice);
    }

    /**
     * Odpowiedzi z poprawnego (uzupełnionego w portalu) pliku: dla każdego dostawcy z kwotami szukamy podziału jego
     * nomenklatury z tego miesiąca na kolumny z kwotami i „nie liczyć”, który najlepiej daje kwoty z portalu (przy remisie
     * bliższy nomenklaturze z Ustawień). Podział z różnicą do {@link #tolerance} zastępuje wcześniejsze odpowiedzi
     * tej nomenklatury; dostawcy bez takiego podziału trafiają na listę {@code unmatched}.
     */
    @Transactional
    public TurnoverRuleImport learn(UUID storeId, MultipartFile file, YearMonth month, UUID userId) {
        TurnoverCsv csv = TurnoverCsv.parse(TurnoverCategoryService.bytes(file));
        YearMonth period = period(csv, month);
        // Uzupełniony plik z portalu ma tych samych dostawców DDD co szablon: też zapamiętujemy ich NIP-y do wierności.
        dddSuppliers.remember(storeId, csv.suppliers(), period);
        Columns columns = columns(csv, Map.of());
        Map<String, Map<String, Segment>> bought = purchases(storeId, csv, period, columns);

        Set<String> unknown = new LinkedHashSet<>();
        List<String> unmatched = new ArrayList<>();
        List<TurnoverRule> created = new ArrayList<>();
        AppUser user = rules.user(userId);
        Set<String> seen = new HashSet<>();
        int matched = 0;
        boolean anyAmount = false;
        for (SupplierRow row : csv.suppliers()) {
            if (!seen.add(row.nip()) || NOT_SUPPLIERS.contains(row.nip())) {
                continue;
            }
            Map<TurnoverCategory, BigDecimal> portal = new LinkedHashMap<>();
            csv.categoryColumns().forEach((column, name) -> {
                BigDecimal amount = amount(csv.cell(row.row(), column));
                if (amount == null) {
                    return;
                }
                TurnoverCategory category = columns.byColumn.get(column);
                if (category == null) {
                    unknown.add(name);
                } else {
                    portal.merge(category, amount, BigDecimal::add);
                }
            });
            anyAmount |= !portal.isEmpty();
            Map<String, Segment> regions = new TreeMap<>(bought.getOrDefault(row.nip(), Map.of()));
            regions.values().removeIf(region -> !region.counts());
            if (portal.isEmpty() || regions.isEmpty()) {
                continue;
            }
            Split split = split(new ArrayList<>(regions.values()), new ArrayList<>(portal.keySet()), portal);
            BigDecimal ours = regions.values().stream().map(Segment::amount).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal theirs = portal.values().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
            if (split.error() > tolerance(theirs)) {
                unmatched.add(row.name() + " (NIP " + row.nip() + "): portal " + money(theirs) + ", zakup "
                        + money(ours));
                continue;
            }
            matched++;
            List<String> codes = new ArrayList<>(regions.keySet());
            for (int index = 0; index < codes.size(); index++) {
                created.add(new TurnoverRule(row.nip(), row.name(), codes.get(index), split.targets().get(index),
                        TurnoverRuleSource.PORTAL_FILE, period.atDay(1), user));
            }
        }
        if (!anyAmount) {
            throw ApiException.badRequest("W pliku nie ma kwot: wgraj plik uzupełniony w portalu");
        }
        rules.replace(created, user);
        return new TurnoverRuleImport(matched, created.size(), unmatched, List.copyOf(unknown));
    }

    /** Dopuszczalna różnica podziału (grosze): 5 zł albo 1% kwoty z portalu. */
    private static long tolerance(BigDecimal portal) {
        return Math.max(500, cents(portal.abs()) / 100);
    }

    /**
     * Podział nomenklatury dostawcy ({@code regions}) na kolumny {@code options} albo „nie liczyć” ({@code null}) z najmniejszą sumą
     * różnic do kwot z portalu; przy remisie mniej odstępstw od nomenklatury. Za dużo kodów: tylko Ustawienia.
     */
    private static Split split(List<Segment> regions, List<TurnoverCategory> options,
            Map<TurnoverCategory, BigDecimal> portal) {
        int choices = options.size() + 1;
        long[] amounts = regions.stream().mapToLong(region -> cents(region.amount())).toArray();
        long[] wanted = options.stream().mapToLong(option -> cents(portal.get(option))).toArray();
        int[] natural = new int[regions.size()];
        for (int index = 0; index < regions.size(); index++) {
            TurnoverCategory usual = regions.get(index).main();
            natural[index] = usual != null && options.contains(usual) ? options.indexOf(usual) : options.size();
        }
        long combinations = 1;
        for (int index = 0; index < regions.size() && combinations <= MAX_SPLITS; index++) {
            combinations *= choices;
        }
        int[] best = natural.clone();
        long bestError = error(natural, amounts, wanted);
        int bestMoves = 0;
        if (combinations <= MAX_SPLITS) {
            int[] split = new int[regions.size()];
            for (long combination = 0; combination < combinations; combination++) {
                long rest = combination;
                int moves = 0;
                for (int index = 0; index < split.length; index++) {
                    split[index] = (int) (rest % choices);
                    rest /= choices;
                    if (split[index] != natural[index]) {
                        moves++;
                    }
                }
                long error = error(split, amounts, wanted);
                if (error < bestError || error == bestError && moves < bestMoves) {
                    best = split.clone();
                    bestError = error;
                    bestMoves = moves;
                }
            }
        }
        List<TurnoverCategory> targets = new ArrayList<>();
        for (int choice : best) {
            targets.add(choice < options.size() ? options.get(choice) : null);
        }
        return new Split(targets, bestError);
    }

    private static long error(int[] split, long[] amounts, long[] wanted) {
        long[] sums = new long[wanted.length];
        for (int index = 0; index < split.length; index++) {
            if (split[index] < wanted.length) {
                sums[split[index]] += amounts[index];
            }
        }
        long error = 0;
        for (int index = 0; index < wanted.length; index++) {
            error += Math.abs(sums[index] - wanted[index]);
        }
        return error;
    }

    private record Split(List<TurnoverCategory> targets, long error) {
    }

    private static YearMonth period(TurnoverCsv csv, YearMonth month) {
        YearMonth period = month != null ? month : csv.month();
        if (period == null) {
            throw ApiException.badRequest("Wybierz miesiąc: w pliku nie ma miesiąca (np. „lis.26”)");
        }
        if (period.isAfter(YearMonth.now(StoreTime.ZONE))) {
            throw ApiException.badRequest("Miesiąc " + period + " jeszcze się nie zaczął");
        }
        return period;
    }

    /**
     * Kolumny pliku -> kategorie po nazwie. Kolumna bez kodów nomenklatury i bez odpowiedzi, która by do niej
     * prowadziła, zostaje pusta ({@code unmapped}).
     */
    private Columns columns(TurnoverCsv csv, Map<String, Map<String, TurnoverRule>> saved) {
        Map<String, TurnoverCategory> byName = new HashMap<>();
        Map<String, List<TurnoverCategory>> byCode = new HashMap<>();
        for (TurnoverCategory category : categories.findActive()) {
            byName.put(TurnoverCategoryService.key(category.getName()), category);
            category.getNomenclatureCodes()
                    .forEach(code -> byCode.computeIfAbsent(code, key -> new ArrayList<>()).add(category));
        }
        Set<TurnoverCategory> answered = new HashSet<>();
        Set<String> knownNips = new HashSet<>();
        saved.forEach((nip, regions) -> regions.values().forEach(rule -> {
            if (rule.getCategory() != null) {
                answered.add(rule.getCategory());
            }
        }));
        Columns columns = new Columns(byCode, knownNips);
        csv.categoryColumns().forEach((column, name) -> {
            TurnoverCategory category = byName.get(TurnoverCategoryService.key(name));
            if (category != null) {
                columns.byColumn.put(column, category);
                columns.columnOf.putIfAbsent(category, column);
            }
            if (category == null || category.getNomenclatureCodes().isEmpty() && !answered.contains(category)) {
                columns.unmapped.add(name);
            }
        });
        return columns;
    }

    /** Kolumny pliku z kategoriami i nomenklatura kategorii. */
    private static final class Columns {
        private final Map<Integer, TurnoverCategory> byColumn = new TreeMap<>();
        private final Map<TurnoverCategory, Integer> columnOf = new HashMap<>();
        private final List<String> unmapped = new ArrayList<>();
        private final Map<String, List<TurnoverCategory>> byCode;
        private final Set<String> knownNips;

        Columns(Map<String, List<TurnoverCategory>> byCode, Set<String> knownNips) {
            this.byCode = byCode;
            this.knownNips = knownNips;
        }

        TurnoverCategory byId(UUID id) {
            return columnOf.keySet().stream().filter(category -> category.getId().equals(id)).findFirst()
                    .orElse(null);
        }

        List<TurnoverFileResult.Option> options() {
            return columnOf.entrySet().stream().sorted(Map.Entry.comparingByValue())
                    .map(entry -> new TurnoverFileResult.Option(entry.getKey().getId(), entry.getKey().getName()))
                    .toList();
        }
    }

    private static Target target(String answer, Columns columns) {
        if (SKIP.equals(answer)) {
            return Target.SKIPPED;
        }
        try {
            return new Target(columns.byId(UUID.fromString(answer)), false);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("Nieprawidłowy wybór kolumny");
        }
    }

    /** Gdzie idzie zakup dostawcy w nomenklaturze: kolumna, „nie liczyć” ({@code skipped}) albo nigdzie (kolumny nie ma w pliku). */
    private record Target(TurnoverCategory category, boolean skipped) {
        static final Target SKIPPED = new Target(null, true);
    }

    /**
     * Zakup dostawców z miesiąca: NIP -> kod nomenklatury -> zakup ({@link Segment}). Zakup kodów
     * dostawców bez NIP-u, z NIP-em bazy ITM i spoza listy dostawców sklepu jest pominięty.
     */
    private Map<String, Map<String, Segment>> purchases(UUID storeId, TurnoverCsv csv, YearMonth period,
            Columns columns) {
        // NIP dostawcy bez wiersza w pliku, połączony ze starym NIP-em z wiersza, liczy się w tym wierszu.
        Set<String> fileNips = new HashSet<>();
        csv.suppliers().forEach(row -> fileNips.add(row.nip()));
        Map<String, Set<String>> linked = nipChanges.linkedNips(storeId);
        Map<String, String> nipByCode = new HashMap<>();
        for (Supplier supplier : suppliers.findImported(storeId)) {
            String nip = digits(supplier.getNip());
            if (nip != null && !NOT_SUPPLIERS.contains(nip)) {
                if (!fileNips.contains(nip)) {
                    nip = linked.getOrDefault(nip, Set.of()).stream().filter(fileNips::contains).sorted().findFirst()
                            .orElse(nip);
                }
                nipByCode.put(supplier.getCode(), nip);
                columns.knownNips.add(nip);
            }
        }
        Map<String, Map<String, Segment>> bought = new HashMap<>();
        for (SupplierPurchase row : lines.sumPurchaseBySupplierAndNomenclature(storeId, TYPES,
                period.atDay(1).atStartOfDay(), period.plusMonths(1).atDay(1).atStartOfDay())) {
            String nip = nipByCode.get(row.getSupplierCode());
            if (nip == null) {
                continue;
            }
            String code = row.getNomenclatureCode() == null ? "" : row.getNomenclatureCode().replaceAll("\\s", "");
            Match match = categories(code, columns.byCode, columns.columnOf::containsKey);
            String key = match != null ? match.code() : code.length() >= 2 ? code.substring(0, 2) : "";
            Segment segment = bought.computeIfAbsent(nip, ignored -> new HashMap<>())
                    .computeIfAbsent(key, ignored -> new Segment(match == null ? List.of() : match.categories()));
            segment.amount = segment.amount.add(row.getPurchaseValue());
        }
        return bought;
    }

    /**
     * Zakup dostawcy w nomenklaturze: kod kategorii z Ustawień, który pasuje do linii, albo rejon linii bez kategorii
     * ({@code defaults} puste). Kilka kategorii = kod jest w kilku kolumnach pliku.
     */
    private static final class Segment {
        private final List<TurnoverCategory> defaults;
        private BigDecimal amount = BigDecimal.ZERO;

        Segment(List<TurnoverCategory> defaults) {
            this.defaults = defaults;
        }

        BigDecimal amount() {
            return amount.setScale(2, RoundingMode.HALF_UP);
        }

        /** Kwota po zaokrągleniu różna od zera (nomenklatura wyzerowana korektą nie wymaga decyzji). */
        boolean counts() {
            return amount().signum() != 0;
        }

        /** Jedyna kategoria nomenklatury ({@code null}: brak albo kilka). */
        TurnoverCategory main() {
            return defaults.size() == 1 ? defaults.get(0) : null;
        }

        /** Pytamy, gdy nomenklatura nie wskazuje jednej kolumny albo dostawca kupuje w kilku kolumnach. */
        boolean needsQuestion(Set<TurnoverCategory> usual) {
            return main() == null || usual.size() > 1;
        }

        /** Podpowiedź: kolumna nomenklatury, jedyna kolumna dostawcy albo „nie liczyć”; kod w kilku kolumnach = brak. */
        String suggestion(Set<TurnoverCategory> usual) {
            if (main() != null) {
                return main().getId().toString();
            }
            if (defaults.size() > 1) {
                return null;
            }
            return usual.size() == 1 ? usual.iterator().next().getId().toString() : SKIP;
        }
    }

    /**
     * Kategorie spełniające {@code allowed} z najdłuższym kodem, którym zaczyna się kod nomenklatury linii (kilka, gdy
     * kod się powtarza); {@code null}, gdy żadna.
     */
    private static Match categories(String code, Map<String, List<TurnoverCategory>> byCode,
            Predicate<TurnoverCategory> allowed) {
        for (int length = Math.min(6, code.length() - code.length() % 2); length >= 2; length -= 2) {
            List<TurnoverCategory> found = byCode.getOrDefault(code.substring(0, length), List.of()).stream()
                    .filter(allowed).toList();
            if (!found.isEmpty()) {
                return new Match(code.substring(0, length), found);
            }
        }
        return null;
    }

    /** Pasujący kod kategorii z Ustawień i kategorie z tym kodem. */
    private record Match(String code, List<TurnoverCategory> categories) {
    }

    /** Kwota z komórki portalu ({@code 1 234,56}, {@code -1875,73}, {@code 0,00}); {@code null}, gdy pusta albo nie liczba. */
    static BigDecimal amount(String cell) {
        String plain = cell == null ? "" : cell.replaceAll("[\\s\\u00a0\"]", "").replace(',', '.');
        if (plain.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(plain);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static long cents(BigDecimal value) {
        return value.setScale(2, RoundingMode.HALF_UP).unscaledValue().longValueExact();
    }

    private static String money(BigDecimal value) {
        return String.format(java.util.Locale.forLanguageTag("pl-PL"), "%,.2f", value);
    }

    private static String digits(String nip) {
        if (nip == null) {
            return null;
        }
        String digits = nip.replaceAll("\\D", "");
        return digits.length() == 10 ? digits : null;
    }
}
