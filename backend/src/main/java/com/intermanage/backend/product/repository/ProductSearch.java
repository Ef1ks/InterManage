package com.intermanage.backend.product.repository;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;

import com.intermanage.backend.document.entity.Document;
import com.intermanage.backend.document.entity.DocumentLine;
import com.intermanage.backend.document.entity.DocumentType;
import com.intermanage.backend.pricecheck.entity.CadencierItem;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCode;

import jakarta.persistence.criteria.CriteriaBuilder;
import jakarta.persistence.criteria.Expression;
import jakarta.persistence.criteria.Nulls;
import jakarta.persistence.criteria.Path;
import jakarta.persistence.criteria.Predicate;
import jakarta.persistence.criteria.Root;
import jakarta.persistence.criteria.Subquery;

/**
 * Wyszukiwarka kartoteki sklepu. Zapytanie dzielimy na słowa i każde musi pasować do produktu, w dowolnej kolejności
 * i jako fragment: "fil swie" znajdzie "FILET SWIEZY KL A". Słowo pasuje do fragmentu nazwy lub marki, początku EAN
 * (głównego z kartoteki albo każdego obowiązującego z multikodów, z zerami wiodącymi i bez, bo EAN-8 i krótkie kody
 * są w bazie dopełnione zerami do 13 znaków) albo fragmentu ITM8. {@code *} w słowie to dowolny ciąg znaków,
 * {@code ?} jeden znak; w EAN-ie i ITM8 słowo z nimi jest całym kodem jak w Excelu ({@code 5923532*} = kody od
 * 5923532). Wielkość liter nie ma znaczenia.
 */
public final class ProductSearch {

    /** Najpierw aktywne w systemie sklepu, potem alfabetycznie. */
    public static final Sort ORDER = Sort.by(Sort.Order.desc("active").nullsLast(), Sort.Order.asc("name"));

    /** Słowo z samych cyfr (i gwiazdek) szukamy też wśród wszystkich EAN-ów artykułu z multikodów. */
    private static final Pattern DIGITS = Pattern.compile("[\\d*?]*\\d[\\d*?]*");

    /** Najkrótszy kod (bez zer wiodących) szukany po indeksach: krótszy to raczej liczba z nazwy ("500"). */
    private static final int MIN_CODE_LENGTH = 6;

    private ProductSearch() {
    }

    /** Słowa zapytania: małe litery, bez znaków specjalnych LIKE (% i _ w nazwach produktów praktycznie nie ma). */
    public static List<String> words(String query) {
        if (query == null) {
            return List.of();
        }
        return Arrays.stream(query.toLowerCase(Locale.ROOT).replace("%", "").replace("_", "").trim().split("\\s+"))
                .filter(word -> !word.isEmpty())
                .toList();
    }

    /** Produkty sklepu z działów o podanych początkach NOM ("36" pasuje do "36 60 02"). */
    public static Specification<Product> inStoreWithNomenclature(UUID storeId, List<String> prefixes) {
        return (root, query, cb) -> cb.and(
                cb.equal(root.get("store").get("id"), storeId),
                cb.or(prefixes.stream().map(prefix -> cb.like(root.get("nomenclature"), prefix + "%"))
                        .toArray(Predicate[]::new)));
    }

    /**
     * Kolejność zamiast warunku: od ostatniego przyjęcia PZ artykułu w jego sklepie (linie z ceną, bez dokumentów
     * oznaczonych jako błędne), potem jak {@link #ORDER}. Zapytanie nie może mieć własnego sortowania.
     */
    public static Specification<Product> lastDeliveredFirst() {
        return (root, query, cb) -> {
            Subquery<LocalDateTime> last = query.subquery(LocalDateTime.class);
            Root<DocumentLine> line = last.from(DocumentLine.class);
            Path<Document> document = line.get("document");
            last.select(cb.greatest(document.<LocalDateTime>get("documentDate"))).where(
                    cb.equal(line.get("itm8"), root.get("itm8")),
                    cb.equal(document.get("store"), root.get("store")),
                    cb.equal(document.get("type"), DocumentType.PZ),
                    cb.isNull(document.get("errorMarkedAt")),
                    cb.greaterThan(line.<BigDecimal>get("purchasePrice"), BigDecimal.ZERO),
                    cb.greaterThan(line.<BigDecimal>get("quantity"), BigDecimal.ZERO));
            query.orderBy(cb.desc(last, Nulls.LAST), cb.desc(root.get("active"), Nulls.LAST), cb.asc(root.get("name")));
            return cb.conjunction();
        };
    }

    /** Produkty sklepu aktywne w kartotece. */
    public static Specification<Product> activeInStore(UUID storeId) {
        return (root, query, cb) -> cb.and(
                cb.equal(root.get("store").get("id"), storeId),
                cb.isTrue(root.get("active")));
    }

    /**
     * Kod ze słowa zapytania: same cyfry (bez {@code *} i {@code ?}), bez zer wiodących, od {@link #MIN_CODE_LENGTH}
     * cyfr, czyli zeskanowany albo wpisywany EAN lub ITM8. Taki kod szukamy po indeksach
     * ({@link ProductRepository#findItm8sByCodePrefix}), a nie w nazwie i marce.
     */
    public static Optional<String> codeKey(String word) {
        if (word.isEmpty() || !word.chars().allMatch(ch -> ch >= '0' && ch <= '9')) {
            return Optional.empty();
        }
        String key = word.replaceFirst("^0+", "");
        return key.length() >= MIN_CODE_LENGTH ? Optional.of(key) : Optional.empty();
    }

    /**
     * Górna granica (bez niej) kodów zaczynających się od {@code key}: ta sama długość, liczba o jeden większa
     * ("1304894000009" → "1304894000010"), bo ciągi cyfr sortują się tak samo w każdej kolacji (znak po '9', np. ':',
     * już nie: w kolacji z locale stoi przed cyframi). Same dziewiątki: "A", bo każdy kod nie mniejszy od nich się
     * od nich zaczyna, a litery stoją za cyframi.
     */
    public static String codeRangeEnd(String key) {
        char[] digits = key.toCharArray();
        for (int i = digits.length - 1; i >= 0; i--) {
            if (digits[i] < '9') {
                digits[i]++;
                return new String(digits);
            }
            digits[i] = '0';
        }
        return "A";
    }

    public static Specification<Product> inStoreMatching(UUID storeId, List<String> words) {
        return inStoreMatching(storeId, words, Map.of());
    }

    /**
     * Jak {@link #inStoreMatching(UUID, List)}, ale słowa z {@code codes} (kod → ITM8 artykułów, których EAN, multikod
     * albo ITM8 bez zer zaczyna się od niego, znalezione wcześniej po indeksach) pasują tylko do tych artykułów. Bez
     * tego słowo z cyframi sprawdzało każdy artykuł sklepu i jego multikody (sklep 09575: 174 tys. artykułów, 0,55 s
     * na zapytanie, a lista robi dwa: strona i liczba).
     */
    public static Specification<Product> inStoreMatching(UUID storeId, List<String> words,
            Map<String, ? extends Collection<String>> codes) {
        return (root, query, cb) -> {
            List<Predicate> all = new ArrayList<>();
            all.add(cb.equal(root.get("store").get("id"), storeId));
            for (String word : words) {
                Collection<String> itm8s = codes.get(word);
                if (itm8s != null) {
                    all.add(itm8s.isEmpty() ? cb.disjunction() : root.get("itm8").in(itm8s));
                    continue;
                }
                String pattern = word.replace('*', '%').replace('?', '_');
                boolean wildcard = !pattern.equals(word);
                String contains = "%" + pattern + "%";
                String eanPattern = wildcard ? pattern : pattern + "%";
                List<Predicate> any = new ArrayList<>(List.of(
                        cb.like(cb.lower(root.get("name")), contains),
                        cb.like(cb.lower(root.get("brand")), contains),
                        cb.like(root.get("ean"), eanPattern),
                        cb.like(root.get("itm8"), wildcard ? pattern : contains)));
                if (DIGITS.matcher(word).matches()) {
                    any.add(cb.like(withoutLeadingZeros(cb, root.get("ean")), eanPattern));
                    Subquery<Integer> code = query.subquery(Integer.class);
                    Root<ProductCode> c = code.from(ProductCode.class);
                    code.select(cb.literal(1)).where(
                            cb.equal(c.get("storeId"), storeId),
                            cb.isTrue(c.get("current")),
                            cb.equal(c.get("itm8"), root.get("itm8")),
                            cb.or(cb.like(c.get("ean"), eanPattern),
                                    cb.like(withoutLeadingZeros(cb, c.get("ean")), eanPattern)));
                    any.add(cb.exists(code));
                }
                all.add(cb.or(any.toArray(Predicate[]::new)));
            }
            return cb.and(all.toArray(Predicate[]::new));
        };
    }

    /** Stan w przedziale (granice włącznie, pusta = bez granicy) i znak stanu: POSITIVE, ZERO albo NEGATIVE. */
    public static Specification<Product> withStock(String sign, BigDecimal from, BigDecimal to) {
        return (root, query, cb) -> {
            Path<BigDecimal> stock = root.get("stock");
            List<Predicate> all = new ArrayList<>(between(cb, stock, from, to));
            if ("POSITIVE".equals(sign)) {
                all.add(cb.greaterThan(stock, BigDecimal.ZERO));
            } else if ("ZERO".equals(sign)) {
                all.add(cb.or(cb.isNull(stock), cb.equal(stock, BigDecimal.ZERO)));
            } else if ("NEGATIVE".equals(sign)) {
                all.add(cb.lessThan(stock, BigDecimal.ZERO));
            }
            return cb.and(all.toArray(Predicate[]::new));
        };
    }

    public static Specification<Product> withRotation(BigDecimal from, BigDecimal to) {
        return (root, query, cb) -> cb.and(between(cb, root.get("rotation"), from, to).toArray(Predicate[]::new));
    }

    /** Cena zakupu netto i cena sprzedaży brutto (w promocji regularna) w przedziałach, granice włącznie. */
    public static Specification<Product> withPrices(BigDecimal purchaseFrom, BigDecimal purchaseTo,
            BigDecimal saleFrom, BigDecimal saleTo) {
        return (root, query, cb) -> {
            List<Predicate> all = new ArrayList<>(between(cb, root.get("purchasePrice"), purchaseFrom, purchaseTo));
            all.addAll(between(cb, root.get("salePrice"), saleFrom, saleTo));
            return cb.and(all.toArray(Predicate[]::new));
        };
    }

    /** Wartość stanu w cenach zakupu netto (stan × cena zakupu) w przedziale, granice włącznie. */
    public static Specification<Product> withStockValue(BigDecimal from, BigDecimal to) {
        return (root, query, cb) -> cb.and(between(cb,
                cb.prod(root.<BigDecimal>get("stock"), root.<BigDecimal>get("purchasePrice")), from, to)
                .toArray(Predicate[]::new));
    }

    /** Podrodzina artykułu zaczyna się od któregoś kodu (rejon "01", rodzina "0101", podrodzina "010101"). */
    public static Specification<Product> inNomenclatures(List<String> codes) {
        return (root, query, cb) -> cb.or(codes.stream()
                .map(code -> cb.like(root.get("subfamilyCode"), code + "%"))
                .toArray(Predicate[]::new));
    }

    /** Artykuł na bieżącej liście cadencier sklepu ({@code present}) albo poza nią. */
    public static Specification<Product> inCadencier(UUID storeId, boolean present) {
        return (root, query, cb) -> {
            Subquery<Integer> item = query.subquery(Integer.class);
            Root<CadencierItem> c = item.from(CadencierItem.class);
            item.select(cb.literal(1)).where(
                    cb.equal(c.get("storeId"), storeId),
                    cb.equal(c.get("itm8"), root.get("itm8")));
            return present ? cb.exists(item) : cb.not(cb.exists(item));
        };
    }

    private static Expression<String> withoutLeadingZeros(CriteriaBuilder cb, Path<String> ean) {
        return cb.function("ltrim", String.class, ean, cb.literal("0"));
    }

    private static List<Predicate> between(CriteriaBuilder cb, Expression<BigDecimal> value, BigDecimal from,
            BigDecimal to) {
        List<Predicate> all = new ArrayList<>();
        if (from != null) {
            all.add(cb.greaterThanOrEqualTo(value, from));
        }
        if (to != null) {
            all.add(cb.lessThanOrEqualTo(value, to));
        }
        return all;
    }
}
