package com.intermanage.backend.stocktake.component;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

import com.intermanage.backend.stocktake.dto.AnomalyFacts;
import com.intermanage.backend.stocktake.dto.AnomalyFacts.Article;
import com.intermanage.backend.stocktake.dto.AnomalyFacts.Movement;
import com.intermanage.backend.stocktake.dto.AnomalyFacts.Sale;
import com.intermanage.backend.stocktake.dto.AnomalyFacts.TransferLine;

/**
 * Liczenie do raportu anomalii, bez AI: łączy smaki jednego towaru, zbiera marki z różnicami w jedną stronę, szuka
 * dowodów w dokumentach i sprzedaży i składa z tego tekst dla modelu. Progi i wzorce były sprawdzane na prawdziwych
 * arkuszach 10023 z 12.01.2026 (także na przetasowanych różnicach); zanim dojdzie nowy, trzeba go tak samo sprawdzić.
 */
public final class AnomalyAnalyzer {

    /** Od tylu złotych artykuł trafia na listę dla modelu. */
    static final double LISTED_VALUE = 40;
    /** Tak duża różnica nigdy nie znika z raportu: gdy model jej nie opisze, dopisuje ją program. */
    static final double BIG_VALUE = 500;
    static final double NEVER_RECEIVED_VALUE = 20;
    /** Ile dni sprzedaży po liczeniu dowodzi, że towaru nie policzono. */
    public static final int DAYS_AFTER = 14;
    /** Artykuł bez sprzedaży od tylu dni przed liczeniem dostaje o tym uwagę. */
    private static final int STALE_DAYS = 23;
    private static final int BRAND_ARTICLES = 3;
    private static final double BRAND_VALUE = 300;
    private static final int LISTED_PER_BRAND = 15;
    private static final int DOCUMENT_ROWS = 6;
    private static final int NOTES_LENGTH = 200;
    private static final int FLAVOURS_LENGTH = 80;

    private static final String PET_FOOD = "0130";
    private static final Set<String> INBOUND = Set.of("PZ", "MM", "PPP", "NB", "WZ", "PK");
    private static final Set<String> NO_BRAND = Set.of("", "0", "INNA", "BRAK", "NASZ WYROB", "BEZGLUTE", "WIEJ ZIEMN");
    /** Mercalys ucina markę do 10 znaków; te trzy wracają do pełnej nazwy na raporcie. */
    private static final Map<String, String> FULL_BRANDS = Map.of("DOLINA NOT", "DOLINA NOTECI", "DOLCE GUST",
            "DOLCE GUSTO", "NUSSBEISSE", "NUSSBEISSER");
    private static final Set<String> NOISE = Set.of("PL", "PET", "PUSZ", "PUSZKA", "SZKLO", "NAPOJ", "NAP", "SK", "MK",
            "ST", "RM", "X", "G", "FM", "LS", "PALETA");
    private static final List<String> PACKS = List.of("KPL", "KOMPLET", "STAND", "ZESTAW", "ZGRZEWKA", "PACK", "MEGAP",
            "EKSPOZYTOR", "DISPLAY", "GRATIS", "PALETA");
    private static final Pattern SIZE = Pattern.compile("(\\d+\\s*[X*]\\s*)?(\\d+(?:[.,]\\d+)?)\\s*(KG|G|GR|L|ML|SZT)\\b");
    private static final Pattern NOT_WORD = Pattern.compile("[^A-ZĄĆĘŁŃÓŚŹŻ]+");
    private static final DateTimeFormatter SHORT_DAY = DateTimeFormatter.ofPattern("dd.MM");
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final Map<String, String> OTHER_MOVES = new LinkedHashMap<>();

    static {
        OTHER_MOVES.put("PL", "likwidacje");
        OTHER_MOVES.put("PPP", "");
        OTHER_MOVES.put("MM", "ruchy między sklepami");
        OTHER_MOVES.put("ZW", "zwroty");
        OTHER_MOVES.put("WZ", "korekty dostawcy");
        OTHER_MOVES.put("RWPO", "potrzeby sklepu");
    }

    private AnomalyAnalyzer() {
    }

    public static Analysis analyze(AnomalyFacts facts) {
        return new Run(facts).analysis();
    }

    /** {@code numbered}: jednostki pod numerami J z tekstu; {@code hinted}: te, które program sam wyjaśnił. */
    public record Analysis(String text, Map<String, Unit> numbered, List<Unit> units, List<BrandGroup> brands,
            Map<Unit, String> hinted, List<Pair> lookAlikes) {
    }

    record Size(String pack, long amount, String unit) {
        boolean sameAmount(Size other) {
            return amount == other.amount && unit.equals(other.unit);
        }
    }

    /** Marka z różnicami w jedną stronę: {@code value} po tej stronie, {@code opposite} po drugiej. */
    public record BrandGroup(String brand, boolean shortage, List<Unit> units, int total, double value,
            double opposite) {
    }

    public record Pair(Unit shortage, Unit surplus, int pieces) {
    }

    private record Item(Article article, String brand, String nomenclature, Size size, List<String> words,
            double unitValue) {
        String family() {
            return head(nomenclature, 4);
        }
    }

    /** Towar po złączeniu smaków. Porównywany przez tożsamość. */
    public static final class Unit {
        final List<Item> items;
        final String brand;
        final String nomenclature;
        final String baseName;
        final String flavours;
        final double quantity;
        final double value;
        final double stock;
        final double counted;
        final double price;
        double sold;
        double received;
        double notCounted;
        boolean neverReceived;
        String supplier = "";
        /** Ilość dostawy równej różnicy, np. „6 z 10.01”; puste, gdy takiej nie ma. */
        String equalDelivery = "";
        /** Nazwa marki na raporcie; puste, gdy towar nie ma marki. */
        String label = "";
        boolean transferred;
        final List<String> notes = new ArrayList<>();

        private Unit(List<Item> items) {
            this.items = items;
            Item first = items.getFirst();
            brand = first.brand();
            nomenclature = first.nomenclature();
            quantity = items.stream().mapToDouble(item -> item.article().difference()).sum();
            value = items.stream().mapToDouble(item -> item.article().value()).sum();
            stock = items.stream().mapToDouble(item -> item.article().stock()).sum();
            counted = items.stream().mapToDouble(item -> item.article().counted()).sum();
            price = items.stream().mapToDouble(item -> Math.abs(item.article().value())).sum()
                    / Math.max(items.stream().mapToDouble(item -> Math.abs(item.article().difference())).sum(), 1e-9);
            if (items.size() == 1) {
                String name = first.article().name().strip();
                baseName = brand.isEmpty() || name.toUpperCase(Locale.ROOT).contains(brand) ? name : name + " " + brand;
                flavours = "";
                return;
            }
            Map<String, Integer> counts = new HashMap<>();
            for (Item item : items) {
                for (String word : item.article().name().strip().split("\\s+")) {
                    counts.merge(word, 1, Integer::sum);
                }
            }
            Predicate<String> common = word -> counts.get(word) == items.size();
            String shared = Arrays.stream(first.article().name().strip().split("\\s+")).filter(common)
                    .collect(Collectors.joining(" "));
            Size size = first.size();
            baseName = brand + " " + (!shared.isEmpty() || size == null ? shared
                    : size.pack() + size.amount() + size.unit());
            flavours = items.stream()
                    .sorted(Comparator.comparingDouble((Item item) -> -Math.abs(item.article().difference()))).limit(7)
                    .map(item -> {
                        String own = Arrays.stream(item.article().name().strip().split("\\s+"))
                                .filter(common.negate()).collect(Collectors.joining(" "));
                        return (own.isEmpty() ? item.article().name().strip() : own) + " "
                                + signed(item.article().difference());
                    }).collect(Collectors.joining("; "));
        }

        String name() {
            return baseName;
        }

        List<Article> articles() {
            return items.stream().map(Item::article).toList();
        }

        private boolean has(String itm8) {
            return items.stream().anyMatch(item -> item.article().itm8().equals(itm8));
        }
    }

    private static final class Run {

        private final AnomalyFacts facts;
        private final Map<String, List<Movement>> movements;
        private final Map<String, List<TransferLine>> protocols = new LinkedHashMap<>();
        private final List<Unit> units;
        private final Map<Unit, List<String>> hints = new IdentityHashMap<>();
        private final List<Pair> swaps = new ArrayList<>();

        Run(AnomalyFacts facts) {
            this.facts = facts;
            this.movements = facts.movements().stream().collect(Collectors.groupingBy(Movement::itm8));
            facts.transfers().forEach(line -> protocols.computeIfAbsent(line.number(), key -> new ArrayList<>())
                    .add(line));
            this.units = units();
            units.forEach(this::collect);
            nameBrands();
        }

        Analysis analysis() {
            findHints();
            findSwaps();
            List<BrandGroup> brands = brands();
            Map<String, Unit> numbered = new LinkedHashMap<>();
            String text = text(brands, numbered);
            Map<Unit, String> hinted = new IdentityHashMap<>();
            hints.forEach((unit, found) -> hinted.put(unit, String.join("; ", found)));
            return new Analysis(text, numbered, units, brands, hinted, lookAlikes());
        }

        // --- łączenie smaków ---

        /** Smaki: ta sama marka, rodzina i wielkość w podobnej cenie; ten sam zestaw słów łączy też droższe kody. */
        private List<Unit> units() {
            List<Item> items = facts.articles().stream().map(Run::item).toList();
            Map<List<Object>, List<Item>> similar = new LinkedHashMap<>();
            for (Item item : items) {
                if (!item.brand().isEmpty() && !Set.of("0", "INNA", "BRAK").contains(item.brand())
                        && item.size() != null && !item.nomenclature().isEmpty()) {
                    similar.computeIfAbsent(List.of(item.brand(), item.family(), item.size()),
                            key -> new ArrayList<>()).add(item);
                }
            }
            List<List<Item>> groups = new ArrayList<>();
            Set<String> grouped = new HashSet<>();
            for (List<Item> group : similar.values()) {
                group.sort(Comparator.comparingDouble(Item::unitValue));
                List<Item> current = new ArrayList<>(List.of(group.getFirst()));
                for (Item item : group.subList(1, group.size())) {
                    if (item.unitValue() <= current.getFirst().unitValue() * 1.1 + .02) {
                        current.add(item);
                    } else {
                        addGroup(groups, grouped, current);
                        current = new ArrayList<>(List.of(item));
                    }
                }
                addGroup(groups, grouped, current);
            }
            items.stream().filter(item -> !grouped.contains(item.article().itm8()))
                    .forEach(item -> groups.add(List.of(item)));

            Map<Object, Integer> firstWithWords = new HashMap<>();
            int[] parent = new int[groups.size()];
            for (int i = 0; i < parent.length; i++) {
                parent[i] = i;
                for (Item item : groups.get(i)) {
                    Integer other = firstWithWords.putIfAbsent(signature(item), i);
                    if (other != null) {
                        int a = root(parent, other);
                        int b = root(parent, i);
                        parent[Math.max(a, b)] = Math.min(a, b);
                    }
                }
            }
            Map<Integer, List<Item>> merged = new LinkedHashMap<>();
            for (int i = 0; i < parent.length; i++) {
                merged.computeIfAbsent(root(parent, i), key -> new ArrayList<>()).addAll(groups.get(i));
            }
            return merged.values().stream().map(Unit::new).toList();
        }

        private static void addGroup(List<List<Item>> groups, Set<String> grouped, List<Item> group) {
            if (group.size() > 1) {
                groups.add(group);
                group.forEach(item -> grouped.add(item.article().itm8()));
            }
        }

        private static int root(int[] parent, int index) {
            int at = index;
            while (parent[at] != at) {
                at = parent[at];
            }
            return at;
        }

        private static Object signature(Item item) {
            if (item.size() == null || item.brand().isEmpty()) {
                return item.article().itm8();
            }
            Set<String> brand = Set.copyOf(Arrays.asList(item.brand().split(" ")));
            return List.of(item.brand(), item.family(), item.size(), new TreeSet<>(item.words().stream()
                    .filter(word -> !NOISE.contains(word) && !brand.contains(word)).toList()));
        }

        private static Item item(Article article) {
            String brand = (article.brand() == null ? "" : article.brand()).toUpperCase(Locale.ROOT)
                    .replaceAll("[^A-Z0-9]+", " ").strip();
            if (brand.startsWith("COCA COLA") || brand.startsWith("COC COLA")) {
                brand = "COCA COLA";
            } else if (brand.startsWith("PEPSI")) {
                brand = "PEPSI";
            }
            String name = article.name().toUpperCase(Locale.ROOT);
            return new Item(article, brand, article.nomenclature() == null ? "" : article.nomenclature(), size(name),
                    words(name), article.difference() == 0 ? 0 : Math.abs(article.value() / article.difference()));
        }

        private static Size size(String name) {
            Matcher found = SIZE.matcher(name);
            if (!found.find()) {
                return null;
            }
            double amount = Double.parseDouble(found.group(2).replace(',', '.'));
            String unit = found.group(3);
            return new Size(found.group(1) == null ? "" : found.group(1).replaceAll("\\s", ""),
                    Math.round(unit.equals("KG") || unit.equals("L") ? amount * 1000 : amount),
                    unit.equals("SZT") ? "szt" : "g");
        }

        private static List<String> words(String name) {
            return NOT_WORD.splitAsStream(SIZE.matcher(name).replaceAll(" ")).filter(word -> word.length() > 1).toList();
        }

        // --- dowody przy towarze ---

        private boolean inPeriod(LocalDate day) {
            return !day.isBefore(facts.previous()) && day.isBefore(facts.day());
        }

        private List<Movement> movements(Unit unit) {
            return unit.items.stream()
                    .flatMap(item -> movements.getOrDefault(item.article().itm8(), List.of()).stream()).toList();
        }

        private List<Movement> receipts(Unit unit) {
            return movements(unit).stream().filter(move -> move.type().equals("PZ") && inPeriod(move.day())
                    && move.quantity() > 0).toList();
        }

        private void collect(Unit unit) {
            List<Movement> receipts = receipts(unit);
            unit.received = receipts.stream().mapToDouble(Movement::quantity).sum();
            unit.sold = unit.items.stream().map(item -> facts.sales().get(item.article().itm8()))
                    .filter(java.util.Objects::nonNull).mapToDouble(Sale::sold).sum();
            unit.neverReceived = unit.sold >= 1
                    && unit.items.stream().noneMatch(item -> facts.everReceived().contains(item.article().itm8()))
                    && movements(unit).stream().noneMatch(move -> INBOUND.contains(move.type())
                            && move.day().isBefore(facts.day()) && move.quantity() > 0);
            Map<String, Double> suppliers = new LinkedHashMap<>();
            receipts.forEach(move -> suppliers.merge(supplier(move), move.quantity(), Double::sum));
            unit.supplier = suppliers.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey)
                    .orElse("");

            double negative = unit.items.stream().mapToDouble(item -> Math.min(item.article().stock(), 0)).sum();
            if (negative < 0 && unit.quantity > 0 && -negative >= .2 * unit.quantity) {
                unit.notes.add("stan w systemie był ujemny (" + plain(negative) + ")");
            }
            compareWithDeliveries(unit, receipts);
            compareWithLaterSales(unit);
            lastSale(unit);
            OTHER_MOVES.forEach((type, label) -> {
                double sum = movements(unit).stream().filter(move -> move.type().equals(type) && inPeriod(move.day()))
                        .mapToDouble(Movement::quantity).sum();
                if (Math.abs(sum) < 1) {
                    return;
                }
                if (type.equals("PPP")) {
                    unit.transferred = true;
                } else {
                    unit.notes.add(label + " " + (sum > 0 ? "+" : "−") + plain(Math.abs(sum)));
                }
            });
            if (unit.items.size() == 1 && "1sza inwent".equals(unit.items.getFirst().article().kind())) {
                unit.notes.add("nowy, pełny bilans od pierwszej dostawy");
            }
            if (unit.items.stream().noneMatch(item -> item.article().scanned())) {
                unit.notes.addFirst("niepoliczony");
            }
        }

        private static void compareWithDeliveries(Unit unit, List<Movement> receipts) {
            double difference = Math.abs(unit.quantity);
            if (difference < 5) {
                return;
            }
            Movement equal = receipts.stream().filter(move -> Math.abs(move.quantity() - difference) < .01)
                    .max(Comparator.comparing(Movement::day)).orElse(null);
            if (equal != null) {
                unit.equalDelivery = plain(equal.quantity()) + " z " + SHORT_DAY.format(equal.day());
                unit.notes.add((unit.quantity < 0 ? "równa całej dostawie "
                        : "nadwyżka taka jak dostawa już wpisana: ") + unit.equalDelivery);
                return;
            }
            double pack = unit.items.getFirst().article().caseSize();
            if (pack >= 6 && difference % pack == 0) {
                unit.notes.add("różnica to " + plain(difference / pack) + " pełne kartony po " + plain(pack));
            }
        }

        /** Sprzedaż po liczeniu większa niż policzone i dowiezione: tego towaru nie policzono. */
        private void compareWithLaterSales(Unit unit) {
            if (unit.quantity >= 0) {
                return;
            }
            LocalDate end = facts.day().plusDays(DAYS_AFTER);
            double missing = 0;
            for (Item item : unit.items) {
                Sale sale = facts.sales().get(item.article().itm8());
                double delivered = movements.getOrDefault(item.article().itm8(), List.of()).stream()
                        .filter(move -> !move.day().isBefore(facts.day()) && move.day().isBefore(end)
                                && move.quantity() > 0).mapToDouble(Movement::quantity).sum();
                double proof = (sale == null ? 0 : sale.after()) - delivered - Math.max(item.article().counted(), 0);
                missing += proof > .5 ? proof : 0;
            }
            if (missing > 0) {
                unit.notCounted = missing;
                unit.notes.add("sprzedaż w " + DAYS_AFTER + " dni po liczeniu dowodzi, że nie policzono co najmniej "
                        + plain(missing) + " szt. z " + plain(-unit.quantity) + " brakujących");
            }
        }

        private void lastSale(Unit unit) {
            if (unit.stock <= 0) {
                return;
            }
            LocalDate last = unit.items.stream().map(item -> facts.sales().get(item.article().itm8()))
                    .filter(sale -> sale != null && sale.last() != null).map(Sale::last)
                    .max(Comparator.naturalOrder()).orElse(null);
            if (last == null) {
                unit.notes.add("bez sprzedaży");
            } else if (last.isBefore(facts.day().minusDays(STALE_DAYS))) {
                unit.notes.add("ostatnia sprzedaż " + DAY.format(last));
            }
        }

        // --- marki ---

        /** Ucięte nazwy marki („DOLCE GUST”, „DOLCE GUSTO”) to jedna marka; karma i żywność o tej samej nazwie to dwie. */
        private void nameBrands() {
            List<String> keys = units.stream().map(unit -> unit.brand.replace(" ", "")).distinct()
                    .sorted(Comparator.comparingInt(String::length).thenComparing(Comparator.naturalOrder())).toList();
            Map<String, String> roots = new HashMap<>();
            for (String key : keys) {
                roots.put(key, keys.stream().filter(other -> other.length() >= 7 && !other.equals(key)
                        && key.startsWith(other)).findFirst().map(roots::get).orElse(key));
            }
            Map<String, String> names = new HashMap<>();
            for (Unit unit : units) {
                names.merge(roots.get(unit.brand.replace(" ", "")), unit.brand,
                        (first, second) -> second.length() > first.length()
                                || second.length() == first.length() && second.compareTo(first) > 0 ? second : first);
            }
            // Kilka artykułów bez nomenklatury albo w złej nie dzieli marki.
            Map<String, int[]> foods = new HashMap<>();
            for (Unit unit : units) {
                if (!NO_BRAND.contains(unit.brand)) {
                    unit.label = names.get(roots.get(unit.brand.replace(" ", "")));
                    int[] counts = foods.computeIfAbsent(unit.label, key -> new int[2]);
                    if (!unit.nomenclature.isEmpty()) {
                        counts[unit.nomenclature.startsWith(PET_FOOD) ? 1 : 0]++;
                    }
                }
            }
            for (Unit unit : units) {
                if (!unit.label.isEmpty()) {
                    int[] counts = foods.get(unit.label);
                    boolean pet = Math.min(counts[0], counts[1]) >= BRAND_ARTICLES && (unit.nomenclature.isEmpty()
                            ? counts[1] > counts[0] : unit.nomenclature.startsWith(PET_FOOD));
                    unit.label = FULL_BRANDS.getOrDefault(unit.label, unit.label) + (pet ? " (KARMA)" : "");
                }
            }
        }

        private List<BrandGroup> brands() {
            Map<String, List<Unit>> byBrand = new LinkedHashMap<>();
            units.stream().filter(unit -> !unit.label.isEmpty() && Math.abs(unit.value) >= 1)
                    .forEach(unit -> byBrand.computeIfAbsent(unit.label, key -> new ArrayList<>()).add(unit));
            List<BrandGroup> found = new ArrayList<>();
            byBrand.forEach((brand, all) -> {
                for (boolean shortage : new boolean[] {true, false}) {
                    List<Unit> side = all.stream().filter(unit -> shortage ? unit.value < 0 : unit.value > 0).toList();
                    double value = sum(side);
                    double opposite = sum(all) - value;
                    if (side.size() >= BRAND_ARTICLES && Math.abs(value) >= BRAND_VALUE
                            && Math.abs(opposite) <= .4 * Math.abs(value)
                            && side.stream().mapToDouble(unit -> Math.abs(unit.value)).max().orElse(0)
                                    <= .8 * Math.abs(value)) {
                        found.add(new BrandGroup(brand, shortage, side, all.size(), value, opposite));
                    }
                }
            });
            found.sort(Comparator.comparingDouble(group -> -Math.abs(group.value())));
            return found;
        }

        // --- sprawdzenia programu ---

        private double moved(Unit unit, Set<String> types, int sign) {
            return movements(unit).stream().filter(move -> types.contains(move.type()) && inPeriod(move.day()))
                    .mapToDouble(move -> Math.max(0, sign * move.quantity())).sum();
        }

        private enum TransferKind {
            INSTEAD_OF_RAW("zamiast surowca"), TO_KITCHEN("na kuchnię"), GRATIS("z gratisów"), OTHER("inne");

            private final String label;

            TransferKind(String label) {
                this.label = label;
            }
        }

        private record Transfer(TransferKind kind, double quantity, String number, LocalDate day, int taken) {
        }

        /**
         * Co stało się w protokołach przeniesienia tego towaru. Zbiorczy protokół na kuchnię zdejmuje wiele towarów
         * i dopisuje kody surowca; gdy zamiast nich stoi zwykły artykuł, ktoś wpisał zły kod.
         */
        private List<Transfer> transfers(Unit unit) {
            List<Transfer> found = new ArrayList<>();
            protocols.forEach((number, lines) -> {
                double quantity = 0;
                double value = 0;
                double added = 0;
                int taken = 0;
                boolean raw = false;
                boolean mainRaw = false;
                boolean gratis = false;
                for (TransferLine line : lines) {
                    if (unit.has(line.itm8())) {
                        quantity += line.quantity();
                        value += line.value();
                    }
                    added += Math.max(line.value(), 0);
                    taken += line.value() < 0 ? 1 : 0;
                    raw |= line.name().contains("SUROWIEC V");
                    mainRaw |= line.name().contains("SUROWIEC V 5");
                    gratis |= line.name().contains("GRATIS");
                }
                if (Math.abs(quantity) < .01) {
                    return;
                }
                TransferKind kind = quantity > 0 && taken >= 5 && value >= .5 * added && !mainRaw
                        ? TransferKind.INSTEAD_OF_RAW
                        : quantity < 0 && raw ? TransferKind.TO_KITCHEN
                        : quantity > 0 && gratis ? TransferKind.GRATIS : TransferKind.OTHER;
                found.add(new Transfer(kind, quantity, number, lines.getFirst().day(), taken));
            });
            return found;
        }

        private void findHints() {
            for (Unit unit : units) {
                if (Math.abs(unit.value) < LISTED_VALUE) {
                    continue;
                }
                double sent = moved(unit, Set.of("MM"), -1);
                double received = moved(unit, Set.of("PZ"), 1) + moved(unit, Set.of("MM"), 1);
                if (unit.quantity > 0 && unit.stock < 0 && sent >= 5 && sent > received) {
                    hint(unit, "WYDANY DO SKLEPÓW BEZ PRZYJĘCIA: wydano " + plain(sent) + ", przyjęto "
                            + plain(received));
                }
                double transferred = transferredAgainstCount(unit);
                if (transferred != 0) {
                    hint(unit, describeTransfer(unit, transferred));
                }
            }
        }

        private void hint(Unit unit, String text) {
            hints.computeIfAbsent(unit, key -> new ArrayList<>()).add(text);
        }

        /** Przeniesienie, które samo tłumaczy różnicę. Liczone na pojedynczym artykule, nie na złączonych smakach. */
        private double transferredAgainstCount(Unit unit) {
            double sum = 0;
            double explained = 0;
            for (Item item : unit.items) {
                double moved = movements.getOrDefault(item.article().itm8(), List.of()).stream()
                        .filter(move -> move.type().equals("PPP") && inPeriod(move.day()))
                        .mapToDouble(Movement::quantity).sum();
                double difference = item.article().difference();
                if (Math.abs(moved) >= 5 && moved * difference < 0 && similar(moved / difference)) {
                    sum += moved;
                    explained += difference;
                }
            }
            boolean whole = explained * unit.quantity > 0 && Math.abs(explained) >= .6 * Math.abs(unit.quantity)
                    && Math.abs(sum) >= 5 && sum * unit.quantity < 0 && similar(sum / unit.quantity);
            return whole ? sum : 0;
        }

        private static boolean similar(double ratio) {
            return Math.abs(ratio) >= .6 && Math.abs(ratio) <= 1.67;
        }

        private String describeTransfer(Unit unit, double sum) {
            List<Transfer> all = transfers(unit);
            Transfer raw = all.stream().filter(one -> one.kind() == TransferKind.INSTEAD_OF_RAW).findFirst()
                    .orElse(null);
            if (raw != null) {
                return "KOD WPISANY ZAMIAST SUROWCA: protokół przeniesienia " + raw.number() + " z "
                        + SHORT_DAY.format(raw.day()) + " zdjął " + raw.taken()
                        + " towarów na kuchnię, a w miejscu kodu surowca wpisano ten artykuł i dostał "
                        + signed(raw.quantity()) + " szt.";
            }
            List<Transfer> gratis = all.stream().filter(one -> one.kind() == TransferKind.GRATIS).toList();
            if (!gratis.isEmpty() && sum > 0) {
                return "GRATISY DOPISANE DO KODU: " + quantityAndLast(gratis);
            }
            List<Transfer> kitchen = all.stream().filter(one -> one.kind() == TransferKind.TO_KITCHEN).toList();
            if (!kitchen.isEmpty() && sum < 0) {
                return "ZDJĘTY NA KUCHNIĘ, A NADAL JEST: " + quantityAndLast(kitchen);
            }
            return "RÓŻNICA Z PRZENIESIENIA: " + signed(sum) + " szt., protokół " + all.stream().limit(2)
                    .map(one -> one.number() + " z " + SHORT_DAY.format(one.day())).collect(Collectors.joining(", "));
        }

        private static String quantityAndLast(List<Transfer> transfers) {
            return signed(transfers.stream().mapToDouble(Transfer::quantity).sum()) + " szt., protokół "
                    + transfers.getLast().number() + " z " + SHORT_DAY.format(transfers.getLast().day());
        }

        /** Brak towaru, który się nie sprzedawał, obok nadwyżki tej samej marki: zestaw na sztuki albo drugi kod. */
        private void findSwaps() {
            Map<String, List<Unit>> byBrand = units.stream().filter(unit -> !unit.label.isEmpty())
                    .collect(Collectors.groupingBy(unit -> unit.label, LinkedHashMap::new, Collectors.toList()));
            for (List<Unit> brand : byBrand.values()) {
                for (Unit shortage : brand) {
                    double untouched = .1 * Math.max(shortage.stock, 1);
                    if (shortage.quantity > -3 || shortage.value > -60 || shortage.counted > untouched
                            || shortage.sold > untouched) {
                        continue;
                    }
                    String name = shortage.baseName.toUpperCase(Locale.ROOT);
                    int most = PACKS.stream().anyMatch(name::contains) ? 48 : 1;
                    double best = Double.MAX_VALUE;
                    Pair pair = null;
                    for (Unit surplus : brand) {
                        if (surplus.quantity <= 0 || surplus.sold <= 0 || !alike(shortage, surplus)) {
                            continue;
                        }
                        for (int pieces = 1; pieces <= most; pieces++) {
                            double ratio = -shortage.quantity * pieces / surplus.quantity;
                            double price = shortage.price / pieces / Math.max(surplus.price, .01);
                            double distance = Math.abs(Math.log(ratio)) + Math.abs(Math.log(price));
                            if (ratio >= (pieces == 1 ? .55 : .85) && ratio <= 1.15 && price >= .6 && price <= 1.5
                                    && distance < best) {
                                best = distance;
                                pair = new Pair(shortage, surplus, pieces);
                            }
                        }
                    }
                    if (pair != null) {
                        swaps.add(pair);
                    }
                }
            }
        }

        private static boolean alike(Unit first, Unit second) {
            Size a = first.items.getFirst().size();
            Size b = second.items.getFirst().size();
            if (a != null && b != null && a.sameAmount(b)) {
                return true;
            }
            Set<String> words = meaningful(first);
            words.retainAll(meaningful(second));
            return !words.isEmpty();
        }

        private static Set<String> meaningful(Unit unit) {
            Set<String> brand = Set.copyOf(Arrays.asList(unit.brand.split(" ")));
            return unit.items.stream().flatMap(item -> item.words().stream())
                    .filter(word -> word.length() > 3 && !NOISE.contains(word) && !brand.contains(word)
                            && !PACKS.contains(word)).collect(Collectors.toCollection(HashSet::new));
        }

        /** Prawie ta sama nazwa i podobna ilość na dwóch kodach, także różnych marek. */
        private List<Pair> lookAlikes() {
            List<Unit> big = units.stream()
                    .filter(unit -> Math.abs(unit.value) >= LISTED_VALUE && Math.abs(unit.quantity) >= 10).toList();
            record Candidate(double score, Pair pair) {
            }
            List<Candidate> found = new ArrayList<>();
            for (Unit shortage : big) {
                if (shortage.quantity > 0) {
                    continue;
                }
                Set<String> words = stems(shortage);
                for (Unit surplus : big) {
                    if (surplus.quantity < 0
                            || !head(surplus.nomenclature, 4).equals(head(shortage.nomenclature, 4))) {
                        continue;
                    }
                    Set<String> other = stems(surplus);
                    Set<String> all = new HashSet<>(words);
                    all.addAll(other);
                    other.retainAll(words);
                    double quantity = -shortage.quantity / surplus.quantity;
                    double value = -shortage.value / surplus.value;
                    double same = all.isEmpty() ? 0 : (double) other.size() / all.size();
                    if (other.size() >= 2 && same >= .6 && quantity >= .8 && quantity <= 1.25 && value >= .5
                            && value <= 2) {
                        found.add(new Candidate(Math.abs(1 - quantity) - same, new Pair(shortage, surplus, 1)));
                    }
                }
            }
            found.sort(Comparator.comparingDouble(Candidate::score));
            Set<Unit> used = new HashSet<>();
            List<Pair> pairs = new ArrayList<>();
            for (Candidate candidate : found) {
                Pair pair = candidate.pair();
                if (!used.contains(pair.shortage()) && !used.contains(pair.surplus())) {
                    pairs.add(pair);
                    used.add(pair.shortage());
                    used.add(pair.surplus());
                }
            }
            pairs.sort(Comparator.comparingDouble(pair -> pair.shortage().value));
            return pairs;
        }

        private static Set<String> stems(Unit unit) {
            Set<String> brand = Arrays.stream(unit.brand.split(" ")).map(word -> head(word, 5))
                    .collect(Collectors.toSet());
            return Arrays.stream(SIZE.matcher(unit.baseName.toUpperCase(Locale.ROOT)).replaceAll(" ")
                            .split("[^A-Z]+")).filter(word -> word.length() > 2 && !NOISE.contains(word))
                    .map(word -> head(word, 5)).filter(word -> !brand.contains(word))
                    .collect(Collectors.toCollection(HashSet::new));
        }

        // --- tekst dla modelu ---

        private String text(List<BrandGroup> brands, Map<String, Unit> numbered) {
            Set<Unit> chosen = new HashSet<>(hints.keySet());
            for (BrandGroup group : brands) {
                group.units().stream().sorted(Comparator.comparingDouble(unit -> -Math.abs(unit.value)))
                        .limit(LISTED_PER_BRAND).forEach(chosen::add);
            }
            swaps.forEach(pair -> chosen.addAll(List.of(pair.shortage(), pair.surplus())));
            Map<Unit, String> numbers = new IdentityHashMap<>();
            units.stream().filter(unit -> Math.abs(unit.value) >= LISTED_VALUE || chosen.contains(unit))
                    .sorted(Comparator.comparing((Unit unit) -> unit.label.isEmpty() ? "~" : unit.label)
                            .thenComparingDouble(unit -> unit.value))
                    .forEach(unit -> {
                        String number = "J" + (numbered.size() + 1);
                        numbered.put(number, unit);
                        numbers.put(unit, number);
                    });
            Map<String, String> suppliers = supplierCodes(numbered.values());

            StringBuilder text = new StringBuilder();
            line(text, "ARKUSZ: " + facts.title() + ", liczenie " + DAY.format(facts.day()) + ", poprzednia inwentura "
                    + DAY.format(facts.previous()));
            line(text, "Pozycji z różnicą: " + units.size() + ", suma " + zloty(sum(units))
                    + ". Sumy marek obejmują wszystkie różnice, lista poniżej te od " + plain(LISTED_VALUE) + " zł.");
            line(text, "\nMARKI");
            for (BrandGroup group : brands) {
                String evidence = java.util.stream.Stream.of(evidence(group.units()), sameDocument(group.units()))
                        .filter(part -> !part.isEmpty()).collect(Collectors.joining("; "));
                line(text, (group.shortage() ? "BRAKI" : "NADWYŻKI") + " | " + group.brand() + " | "
                        + group.units().size() + " z " + group.total() + " artykułów | " + zloty(group.value())
                        + ", w drugą stronę " + zloty(group.opposite()) + " | "
                        + (evidence.isEmpty() ? "bez poszlak" : evidence));
            }
            line(text, "\nMOŻLIWA ZAMIANA KODU");
            for (Pair pair : swaps) {
                line(text, numbers.get(pair.shortage()) + " -> " + numbers.get(pair.surplus()) + " | "
                        + pair.shortage().baseName + " " + signed(pair.shortage().quantity)
                        + (pair.pieces() > 1 ? " po " + pair.pieces() + " szt. = "
                                + signed(pair.shortage().quantity * pair.pieces()) : "")
                        + " | " + pair.surplus().baseName + " " + signed(pair.surplus().quantity));
            }
            List<String> documents = documents();
            if (!documents.isEmpty()) {
                line(text, "\nDOKUMENTY");
                documents.forEach(row -> line(text, row));
            }
            line(text, "\nDOSTAWCY: " + suppliers.entrySet().stream().map(entry -> entry.getValue() + "=" + entry.getKey())
                    .collect(Collectors.joining("; ")));
            line(text, "\nARTYKUŁY");
            String brand = null;
            for (Map.Entry<String, Unit> entry : numbered.entrySet()) {
                Unit unit = entry.getValue();
                String label = unit.label.isEmpty() ? "bez marki" : unit.label;
                if (!label.equals(brand)) {
                    brand = label;
                    line(text, "# " + brand);
                }
                line(text, String.join("|", entry.getKey(), unit.baseName + (unit.flavours.isEmpty() ? ""
                                : " [smaki: " + head(unit.flavours, FLAVOURS_LENGTH) + "]"),
                        signed(unit.quantity), zloty(unit.value), plain(unit.stock) + "→" + plain(unit.counted),
                        plain(unit.sold), plain(unit.received), plain(unit.price),
                        suppliers.getOrDefault(unit.supplier, "-"), head(notes(unit), NOTES_LENGTH)));
            }
            return text.toString().strip();
        }

        private static Map<String, String> supplierCodes(Collection<Unit> listed) {
            Map<String, Long> counts = listed.stream().filter(unit -> !unit.supplier.isEmpty())
                    .collect(Collectors.groupingBy(unit -> unit.supplier, LinkedHashMap::new, Collectors.counting()));
            Map<String, String> codes = new LinkedHashMap<>();
            counts.entrySet().stream().sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                    .forEach(entry -> codes.put(entry.getKey(), "D" + (codes.size() + 1)));
            return codes;
        }

        private String notes(Unit unit) {
            List<String> all = new ArrayList<>(hints.getOrDefault(unit, List.of()));
            if (unit.neverReceived) {
                all.add("NIGDY NIE PRZYJĘTY");
            }
            all.addAll(unit.notes);
            if (unit.transferred && !hints.containsKey(unit)) {
                Map<TransferKind, Double> kinds = new LinkedHashMap<>();
                transfers(unit).forEach(one -> kinds.merge(one.kind(), one.quantity(), Double::sum));
                if (!kinds.isEmpty()) {
                    all.add("przeniesienia: " + kinds.entrySet().stream()
                            .map(entry -> entry.getKey().label + " " + signed(entry.getValue()))
                            .collect(Collectors.joining(", ")));
                }
            }
            return String.join("; ", all);
        }

        /** Poszlaki wspólne dla marki: co najmniej dwa artykuły i 15% marki. */
        private static String evidence(List<Unit> side) {
            Map<String, Predicate<Unit>> checks = new LinkedHashMap<>();
            checks.put("sprzedaż po liczeniu dowodzi niedoliczenia", unit -> unit.notCounted > 0);
            checks.put("policzono 0", unit -> unit.counted <= 0 && unit.quantity < 0);
            checks.put("brak równy całej dostawie", unit -> unit.quantity < 0 && !unit.equalDelivery.isEmpty());
            checks.put("ujemny stan przed liczeniem", unit -> unit.stock < 0);
            checks.put("bez przyjęcia w okresie", unit -> unit.received == 0 && unit.sold > 0);
            List<String> found = new ArrayList<>();
            checks.forEach((label, check) -> {
                long count = side.stream().filter(check).count();
                if (count >= 2 && count >= .15 * side.size()) {
                    found.add(label + " " + count + "×");
                }
            });
            return String.join(", ", found);
        }

        private String sameDocument(List<Unit> side) {
            Map<String, Integer> counts = new LinkedHashMap<>();
            for (Unit unit : side) {
                if (unit.quantity < 0) {
                    receipts(unit).stream().filter(move -> move.quantity() >= 3
                                    && Math.abs(move.quantity() + unit.quantity) < .01)
                            .map(move -> "brak równy dostawie z " + SHORT_DAY.format(move.day()) + " (" + supplier(move)
                                    + ", dok. " + document(move) + ")").distinct()
                            .forEach(label -> counts.merge(label, 1, Integer::sum));
                }
            }
            return counts.entrySet().stream().sorted(Map.Entry.<String, Integer>comparingByValue().reversed()).limit(2)
                    .filter(entry -> entry.getValue() >= 2).map(entry -> entry.getKey() + " " + entry.getValue() + "×")
                    .collect(Collectors.joining(", "));
        }

        private record Receipt(LocalDate day, String supplier, String number, String invoice,
                Map<String, Double> quantities, Map<String, Double> prices) {
        }

        private List<String> documents() {
            Map<List<Object>, Receipt> receipts = new LinkedHashMap<>();
            Map<String, Article> articles = facts.articles().stream()
                    .collect(Collectors.toMap(Article::itm8, article -> article, (first, second) -> first));
            for (String itm8 : articles.keySet()) {
                for (Movement move : movements.getOrDefault(itm8, List.of())) {
                    if (move.type().equals("PZ") && inPeriod(move.day()) && move.quantity() > 0) {
                        Receipt receipt = receipts.computeIfAbsent(List.of(move.day(), supplier(move), move.number()),
                                key -> new Receipt(move.day(), supplier(move), move.number(),
                                        move.supplierDocument() == null ? "" : move.supplierDocument().strip(),
                                        new HashMap<>(), new HashMap<>()));
                        receipt.quantities().merge(itm8, round(move.quantity(), 3), Double::sum);
                        receipt.prices().put(itm8, round(move.price(), 2));
                    }
                }
            }
            record Row(double value, String text) {
            }
            List<Row> rows = new ArrayList<>();
            for (Receipt receipt : receipts.values()) {
                List<Article> equal = receipt.quantities().entrySet().stream()
                        .filter(line -> line.getValue() >= 3
                                && Math.abs(articles.get(line.getKey()).difference() + line.getValue()) < .01)
                        .map(line -> articles.get(line.getKey())).toList();
                if (equal.size() >= 3) {
                    double value = equal.stream().mapToDouble(Article::value).sum();
                    rows.add(new Row(value, head(receipt.supplier(), 30) + ", dok. " + receiptDocument(receipt)
                            + ", przyjęcie " + DAY.format(receipt.day()) + ": brak równy ilości z dokumentu przy "
                            + equal.size() + " z " + receipt.quantities().size() + " linii (" + zloty(value) + ")"));
                }
            }
            List<String> texts = rows.stream().sorted(Comparator.comparingDouble(Row::value)).limit(DOCUMENT_ROWS)
                    .map(Row::text).collect(Collectors.toCollection(ArrayList::new));
            texts.addAll(enteredTwice(new ArrayList<>(receipts.values())));
            return texts;
        }

        private static String receiptDocument(Receipt receipt) {
            return receipt.invoice().isEmpty() ? receipt.number() : receipt.invoice();
        }

        /**
         * Te same pozycje, ilości i ceny od jednego dostawcy, a drugi dokument nie ma własnego numeru faktury. Same
         * powtarzające się ilości to stałe zamówienie, nie błąd.
         */
        private static List<String> enteredTwice(List<Receipt> receipts) {
            receipts.sort(Comparator.comparing(Receipt::day).thenComparing(Receipt::number));
            List<String> found = new ArrayList<>();
            for (int i = 0; i < receipts.size(); i++) {
                Receipt first = receipts.get(i);
                if (first.quantities().size() < 4) {
                    continue;
                }
                for (Receipt second : receipts.subList(i + 1, receipts.size())) {
                    String a = first.invoice().replaceAll("\\W", "").toUpperCase(Locale.ROOT);
                    String b = second.invoice().replaceAll("\\W", "").toUpperCase(Locale.ROOT);
                    if (first.supplier().equals(second.supplier()) && first.quantities().equals(second.quantities())
                            && first.prices().equals(second.prices()) && (a.isEmpty() || b.isEmpty() || a.equals(b))) {
                        double value = first.quantities().entrySet().stream()
                                .mapToDouble(line -> line.getValue() * first.prices().get(line.getKey())).sum();
                        found.add("TA SAMA DOSTAWA WPISANA DWA RAZY: " + head(first.supplier(), 30) + ", "
                                + receiptLabel(first) + " i " + receiptLabel(second) + ": wszystkie "
                                + first.quantities().size() + " pozycji ma te same ilości i ceny, wartość jednej "
                                + plain(value) + " zł");
                    }
                }
            }
            return found;
        }

        private static String receiptLabel(Receipt receipt) {
            return "przyjęcie " + receipt.number() + " z " + SHORT_DAY.format(receipt.day()) + " ("
                    + (receipt.invoice().isEmpty() ? "bez numeru faktury" : "faktura " + receipt.invoice()) + ")";
        }

        private static void line(StringBuilder text, String line) {
            text.append(line).append('\n');
        }
    }

    /** Raport dopisuje do nazwy dostawcy adres po kilku spacjach. */
    private static String supplier(Movement move) {
        return move.supplier() == null ? "" : move.supplier().strip().split(" {3}")[0].strip();
    }

    private static String document(Movement move) {
        return move.supplierDocument() == null || move.supplierDocument().isBlank() ? move.number()
                : move.supplierDocument().strip();
    }

    private static double sum(Collection<Unit> units) {
        return units.stream().mapToDouble(unit -> unit.value).sum();
    }

    private static String head(String text, int length) {
        return text.length() <= length ? text : text.substring(0, length);
    }

    private static double round(double value, int scale) {
        return BigDecimal.valueOf(value).setScale(scale, RoundingMode.HALF_UP).doubleValue();
    }

    private static String plain(double value) {
        return number(BigDecimal.valueOf(value).setScale(Math.abs(value) < 100 ? 2 : 0, RoundingMode.HALF_UP));
    }

    private static String signed(double value) {
        String text = number(BigDecimal.valueOf(value).round(new MathContext(Math.abs(value) < 1000 ? 4 : 6)));
        return value >= 0 ? "+" + text : text;
    }

    private static String zloty(double value) {
        String text = number(BigDecimal.valueOf(value).setScale(0, RoundingMode.HALF_UP));
        return (text.startsWith("-") ? text : "+" + text) + " zł";
    }

    private static String number(BigDecimal value) {
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }
}
