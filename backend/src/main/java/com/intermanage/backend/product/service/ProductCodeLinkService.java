package com.intermanage.backend.product.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.PairEan;
import com.intermanage.backend.common.component.ScaleCode;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.plucard.component.LabelBarcodes;
import com.intermanage.backend.product.dto.ProductCodeLinkResponse;
import com.intermanage.backend.product.dto.ProductCodeLinkResponse.Status;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCode;
import com.intermanage.backend.product.entity.ProductCodeLink;
import com.intermanage.backend.product.entity.ProductDraft;
import com.intermanage.backend.product.mapper.ProductCodeLinkMapper;
import com.intermanage.backend.product.repository.ProductCodeLinkRepository;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductDraftRepository;
import com.intermanage.backend.product.repository.ProductImportRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.repository.ProductSearch;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Kody EAN do dopięcia artykułom w Mercalys: kod z opakowania, którego kasa nie czyta, bo nie ma go przy artykule
 * (zwykle nowy smak w artykule MIX). Sprawdza, czyj jest kod, podpowiada artykuły z podobnymi kodami tego producenta
 * i trzyma zatwierdzone zlecenia. Kod dopina w Mercalys makro ({@code ProductCodeLinkMacroService}); zlecenie kończy
 * się po makrze, gdy kod przyjdzie przy artykule z multikodami albo kartoteką, lub gdy osoba oznaczy je jako zrobione.
 */
@Service
public class ProductCodeLinkService {

    private static final int EAN_LENGTH = 13;
    private static final int ITM8_LENGTH = 13;
    private static final int LIST_LIMIT = 200;
    /** Ile artykułów z podobnym kodem podpowiadamy. */
    private static final int SIMILAR_LIMIT = 12;
    /** Wspólny początek kodu krótszy niż tyle cyfr to już tylko kraj, a nie producent. */
    private static final int MIN_SHARED_DIGITS = 8;
    /** Początek kodu wspólny dla tylu artykułów nic nie mówi (duży producent). */
    private static final int MAX_SHARED_ARTICLES = 60;
    /** Bliski kod różni się najwyżej tyloma ostatnimi cyframi (z kontrolną). */
    private static final int NEAR_DIGITS = 3;
    /** Najkrótszy prefiks firmy GS1 w Polsce: 590 i 4 cyfry. */
    private static final int PRODUCER_DIGITS = 7;
    /** Tyle artykułów marki z początkiem kodu potwierdza, że to numeracja tej marki. */
    private static final int MIN_BRAND_SIBLINGS = 3;
    /** Krótsza „marka” w kartotece to zwykle nie marka (0, UE, POL). */
    private static final int MIN_BRAND_LETTERS = 4;

    /** Najmniejszy i największy procent obniżki kodu promocyjnego (prefiks kodu). */
    public static final int MIN_PERCENT = 10;
    public static final int MAX_PERCENT = 95;
    /** Domyślne kody promocyjne: obniżka o 30, 50 i 70%. */
    public static final List<Integer> DEFAULT_PERCENTS = List.of(30, 50, 70);

    /** Artykuł, który ma teraz ten kod. */
    public record CodeOwner(String itm8, String name) {
    }

    /**
     * Artykuł, do którego dopina się kody. Świeżo założony ({@code product} puste) nie ma jeszcze ITM8: do raportu
     * kartoteki zastępuje go {@code articleEan}, także w polu {@code itm8}.
     */
    public record Target(String itm8, String name, String brand, Short depositCode, String articleEan,
            Product product) {

        static Target of(Product product) {
            return new Target(product.getItm8(), product.getName(), product.getBrand(), product.getDepositCode(), null,
                    product);
        }

        static Target of(ProductDraft draft) {
            String ean = thirteen(draft.getEan());
            return new Target(ean, draft.getName(), draft.getBrand(), null, ean, null);
        }

        public boolean isNew() {
            return product == null;
        }
    }

    /** Opakowanie, w którym artykuł ma kody: wartość „Opak. sprzedaż”, przykładowy kod i jego nazwa. */
    public record PackOption(BigDecimal pack, String ean, String name) {
    }

    /** Stan kodu promocyjnego: nowy (do dopięcia), już przy artykule, przy innym artykule albo czeka na dopięcie. */
    public enum PromoState {
        NEW, PRESENT, OTHER_ARTICLE, WAITING
    }

    /** Kod promocyjny: kod, procent obniżki, współczynnik ceny, stan i artykuł, który go ma (inny artykuł). */
    public record PromoCode(String ean, int percent, BigDecimal priceFactor, PromoState state, String owner) {
    }

    /**
     * Kody promocyjne artykułu. {@code packs} niepuste: kody artykułu mają różne opakowania, a osoba nie wybrała, z
     * którego robić kody (wtedy {@code codes} puste). {@code baseEan}: kod, z którego powstały kody, {@code pack}: jego
     * opakowanie (puste = nieznane).
     */
    public record PromoPlan(Target product, String baseEan, BigDecimal pack, List<PackOption> packs,
            List<PromoCode> codes) {
    }

    /**
     * Kody rozliczone po makrze dopięcia albo oznaczone jako dopięte ręcznie: {@code linked} dopięte, {@code failed}
     * niedopięte z powodem (pominięte, makro przerwane, pusta karta artykułu).
     */
    public record Settled(UUID storeId, List<UUID> linked, Map<UUID, String> failed) {
    }

    /** Artykuł z kodem tego samego producenta: wspólne pierwsze cyfry i liczba kodów artykułu (dużo = MIX). */
    public record SimilarCode(String itm8, String name, String brand, int sharedDigits, long codes) {
    }

    /** Nasz artykuł, do którego należy kod: ile kodów ma wspólnych z artykułem, który ma ten kod gdzie indziej. */
    public record CodeMatch(String itm8, String name, String brand, int sharedCodes) {
    }

    /** {@code exact}: artykuły z tym kodem gdzie indziej, {@code near}: z bliskimi kodami (do 3 ostatnich cyfr). */
    public record ChainMatches(List<CodeMatch> exact, List<SimilarCode> near) {
    }

    private final ProductCodeLinkRepository links;
    private final ProductRepository products;
    private final ProductCodeRepository productCodes;
    private final ProductImportRepository imports;
    private final ProductDraftRepository drafts;
    private final AppUserRepository users;
    private final StoreRepository stores;
    private final ProductCodeLinkMapper mapper;
    private final ApplicationEventPublisher events;

    public ProductCodeLinkService(ProductCodeLinkRepository links, ProductRepository products,
            ProductCodeRepository productCodes, ProductImportRepository imports, ProductDraftRepository drafts,
            AppUserRepository users,
            StoreRepository stores, ProductCodeLinkMapper mapper, ApplicationEventPublisher events) {
        this.events = events;
        this.drafts = drafts;
        this.stores = stores;
        this.links = links;
        this.products = products;
        this.productCodes = productCodes;
        this.imports = imports;
        this.users = users;
        this.mapper = mapper;
    }

    /** EAN z opakowania na 13 cyfrach jak w kartotece; zła długość albo cyfra kontrolna to 400. */
    public static String normalize(String raw) {
        List<String> valid = LabelBarcodes.valid(List.of(raw == null ? "" : raw));
        if (valid.isEmpty()) {
            throw ApiException.badRequest("Kod „" + (raw == null ? "" : raw.strip())
                    + "” nie jest poprawnym EAN-em (zła długość albo cyfra kontrolna)");
        }
        String code = valid.getFirst();
        return "0".repeat(EAN_LENGTH - code.length()) + code;
    }

    /** Kod sklepu albo wagi (od 2) jest w każdym sklepie inny i nie należy do jednego towaru. */
    public static boolean isOfficial(String ean) {
        return PairEan.of(ean) != null;
    }

    /**
     * Kod do dopięcia z kodu podanego przez osobę: kod wagi producenta z etykiety (z wagą w środku) jako jego wzór
     * ({@link ScaleCode#producerTemplate}, Mercalys przyjmuje go bez pytania o cyfrę kontrolną), inny jak
     * {@link #normalize}.
     */
    public static String linkCode(String raw) {
        String template = ScaleCode.producerTemplate(raw == null ? null : raw.replaceAll("\\s", ""));
        return template != null ? template : normalize(raw);
    }

    /** Artykuł z kodem wagi tego samego towaru producenta (wspólne pierwsze 6 cyfr wzoru) i te jego kody. */
    public record ScaleMatch(String itm8, String name, String brand, List<String> codes) {
    }

    /**
     * Artykuły najnowszego raportu z wzorem kodu wagi producenta o tym samym początku co {@code template} (6 cyfr):
     * producent zmienia czasem ostatnią cyfrę wzoru, a towar zostaje ten sam.
     */
    @Transactional(readOnly = true)
    public List<ScaleMatch> sameScaleFamily(UUID storeId, String template) {
        if (!ScaleCode.isProducerTemplate(template)) {
            return List.of();
        }
        String family = ScaleCode.family(template.replaceFirst("^0+", ""));
        UUID newestReport = newestReport(storeId);
        List<String> itm8s = products.findItm8sByCodePrefix(storeId, family, ProductSearch.codeRangeEnd(family));
        if (newestReport == null || itm8s.isEmpty() || itm8s.size() > MAX_SHARED_ARTICLES) {
            return List.of();
        }
        Map<String, Product> inReport = new LinkedHashMap<>();
        Map<String, List<String>> codes = new LinkedHashMap<>();
        for (Product product : products.findByStoreIdAndItm8In(storeId, itm8s)) {
            if (inReport(product, newestReport)) {
                inReport.put(product.getItm8(), product);
                codes.computeIfAbsent(product.getItm8(), key -> new ArrayList<>()).add(product.getEan());
            }
        }
        if (inReport.isEmpty()) {
            return List.of();
        }
        productCodes.findCurrentByItm8s(storeId, List.copyOf(inReport.keySet()))
                .forEach(code -> codes.computeIfAbsent(code.getItm8(), key -> new ArrayList<>()).add(code.getEan()));
        List<ScaleMatch> result = new ArrayList<>();
        inReport.forEach((itm8, product) -> {
            List<String> same = codes.getOrDefault(itm8, List.of()).stream().filter(code -> code != null)
                    .map(code -> code.strip().replaceFirst("^0+", "")).distinct()
                    .filter(code -> ScaleCode.isProducerTemplate(code) && code.startsWith(family)).sorted().toList();
            if (!same.isEmpty()) {
                result.add(new ScaleMatch(itm8, product.getName(), product.getBrand(), same));
            }
        });
        return result;
    }

    /** Artykuły, które mają ten kod teraz (kartoteka i multikody). */
    @Transactional(readOnly = true)
    public List<CodeOwner> owners(UUID storeId, String ean) {
        return owners(storeId, List.of(ean)).getOrDefault(key(ean), List.of());
    }

    /**
     * Artykuły najnowszego raportu z kodem o tym samym początku, od najdłuższego wspólnego. Smaki jednego towaru mają
     * zwykle kolejne numery, więc artykuł z bliskimi kodami jest najlepszą podpowiedzią dla nieznanego kodu.
     */
    @Transactional(readOnly = true)
    public List<SimilarCode> similar(UUID storeId, String ean) {
        String key = key(ean);
        UUID newestReport = newestReport(storeId);
        if (newestReport == null) {
            return List.of();
        }
        Map<String, SimilarCode> found = new LinkedHashMap<>();
        // Bez cyfry kontrolnej: ona jest przypadkowa.
        for (int length = key.length() - 2; length >= MIN_SHARED_DIGITS && found.size() < SIMILAR_LIMIT; length--) {
            String prefix = key.substring(0, length);
            List<String> itm8s = products.findItm8sByCodePrefix(storeId, prefix, ProductSearch.codeRangeEnd(prefix));
            if (itm8s.size() > MAX_SHARED_ARTICLES) {
                break;
            }
            List<String> fresh = itm8s.stream().filter(itm8 -> !found.containsKey(itm8)).toList();
            if (fresh.isEmpty()) {
                continue;
            }
            Map<String, Long> counts = productCodes.findCurrentByItm8s(storeId, fresh).stream()
                    .collect(Collectors.groupingBy(ProductCode::getItm8, Collectors.counting()));
            for (Product product : products.findByStoreIdAndItm8In(storeId, fresh)) {
                if (found.size() < SIMILAR_LIMIT && inReport(product, newestReport)) {
                    found.put(product.getItm8(), new SimilarCode(product.getItm8(), product.getName(),
                            product.getBrand(), length, Math.max(1, counts.getOrDefault(product.getItm8(), 0L))));
                }
            }
        }
        return List.copyOf(found.values());
    }

    /**
     * Nasze artykuły, do których kod należy według wszystkich aktywnych sklepów, także tych bez dostępu osoby. Artykuł
     * innego sklepu łączy się z naszym wspólnym oficjalnym kodem (kartoteka i multikody po obu stronach), a bez niego
     * krajowym ITM8 z tą samą marką (ITM8 bywa użyty drugi raz). Wynik to same artykuły naszego sklepu: nie wolno
     * dokładać do niego sklepów ani danych, z których powstał, bo osoba może nie mieć do nich dostępu.
     */
    @Transactional(readOnly = true)
    public ChainMatches chainMatches(UUID storeId, String ean) {
        UUID newestReport = newestReport(storeId);
        if (newestReport == null) {
            return new ChainMatches(List.of(), List.of());
        }
        String key = key(ean);
        boolean template = ScaleCode.isProducerTemplate(key);
        Map<String, Integer> exact = new LinkedHashMap<>();
        Map<String, Integer> near = new LinkedHashMap<>();
        for (Store store : stores.findActiveOrdered()) {
            if (!store.getId().equals(storeId)) {
                collectMatches(storeId, store.getId(), key, template, exact, near);
            }
        }
        near.keySet().removeAll(exact.keySet());
        Set<String> itm8s = new HashSet<>(exact.keySet());
        itm8s.addAll(near.keySet());
        if (itm8s.isEmpty()) {
            return new ChainMatches(List.of(), List.of());
        }
        Map<String, Long> counts = productCodes.findCurrentByItm8s(storeId, itm8s).stream()
                .collect(Collectors.groupingBy(ProductCode::getItm8, Collectors.counting()));
        List<CodeMatch> matches = new ArrayList<>();
        List<SimilarCode> similar = new ArrayList<>();
        for (Product product : products.findByStoreIdAndItm8In(storeId, itm8s)) {
            String itm8 = product.getItm8();
            if (!inReport(product, newestReport)) {
                continue;
            }
            if (exact.containsKey(itm8)) {
                matches.add(new CodeMatch(itm8, product.getName(), product.getBrand(), exact.get(itm8)));
            } else {
                similar.add(new SimilarCode(itm8, product.getName(), product.getBrand(), near.get(itm8),
                        Math.max(1, counts.getOrDefault(itm8, 0L))));
            }
        }
        matches.sort(Comparator.comparingInt(CodeMatch::sharedCodes).reversed().thenComparing(CodeMatch::itm8));
        similar.sort(Comparator.comparingInt(SimilarCode::sharedDigits).reversed().thenComparing(SimilarCode::itm8));
        return new ChainMatches(matches.stream().limit(SIMILAR_LIMIT).toList(),
                similar.stream().limit(SIMILAR_LIMIT).toList());
    }

    /** Dopisuje nasze artykuły odpowiadające artykułom sklepu {@code otherId} z tym albo bliskim kodem. */
    private void collectMatches(UUID storeId, UUID otherId, String key, boolean template, Map<String, Integer> exact,
            Map<String, Integer> near) {
        UUID otherReport = newestReport(otherId);
        if (otherReport == null) {
            return;
        }
        Set<String> candidates = new HashSet<>(
                products.findItm8sByCodePrefix(otherId, key, ProductSearch.codeRangeEnd(key)));
        int nearDigits = key.length() - NEAR_DIGITS;
        if (!template && nearDigits >= MIN_SHARED_DIGITS) {
            String prefix = key.substring(0, nearDigits);
            List<String> wide = products.findItm8sByCodePrefix(otherId, prefix, ProductSearch.codeRangeEnd(prefix));
            if (wide.size() <= MAX_SHARED_ARTICLES) {
                candidates.addAll(wide);
            }
        }
        if (candidates.isEmpty() || candidates.size() > 2 * MAX_SHARED_ARTICLES) {
            return;
        }
        Map<String, Set<String>> codes = new LinkedHashMap<>();
        Map<String, Product> foreign = new LinkedHashMap<>();
        for (Product product : products.findByStoreIdAndItm8In(otherId, candidates)) {
            if (inReport(product, otherReport)) {
                foreign.put(product.getItm8(), product);
                Set<String> own = codes.computeIfAbsent(product.getItm8(), itm8 -> new HashSet<>());
                if (product.getEan() != null) {
                    own.add(key(product.getEan()));
                }
            }
        }
        if (foreign.isEmpty()) {
            return;
        }
        productCodes.findCurrentByItm8s(otherId, foreign.keySet())
                .forEach(code -> codes.get(code.getItm8()).add(key(code.getEan())));
        // Szukanie po początku trafia też w ITM8 i dłuższe kody: liczą się tylko prawdziwe wspólne cyfry kodu.
        Map<String, Integer> digits = new LinkedHashMap<>();
        codes.forEach((itm8, own) -> digits.put(itm8, own.contains(key) ? Integer.MAX_VALUE
                : own.stream().filter(code -> code.length() == key.length()).mapToInt(code -> shared(code, key))
                        .max().orElse(0)));
        digits.values().removeIf(count -> count < nearDigits || template && count != Integer.MAX_VALUE);
        Set<String> official = digits.keySet().stream().flatMap(itm8 -> codes.get(itm8).stream())
                .filter(ProductCodeLinkService::isOfficial).collect(Collectors.toSet());
        Map<String, List<CodeOwner>> ours = official.isEmpty() ? Map.of() : owners(storeId, List.copyOf(official));
        Map<String, Product> sameItm8 = digits.isEmpty() ? Map.of()
                : products.findByStoreIdAndItm8In(storeId, digits.keySet()).stream()
                        .collect(Collectors.toMap(Product::getItm8, product -> product, (a, b) -> a));
        digits.forEach((itm8, count) -> {
            Map<String, Integer> sharedCodes = new LinkedHashMap<>();
            codes.get(itm8).forEach(code -> ours.getOrDefault(code, List.of()).stream().map(CodeOwner::itm8)
                    .distinct().forEach(our -> sharedCodes.merge(our, 1, Integer::sum)));
            Product same = sameItm8.get(itm8);
            if (sharedCodes.isEmpty() && same != null && !itm8.replaceFirst("^0+", "").startsWith("99")
                    && same.getBrand() != null && !same.getBrand().isBlank() && foreign.get(itm8).getBrand() != null
                    && same.getBrand().strip().equalsIgnoreCase(foreign.get(itm8).getBrand().strip())) {
                sharedCodes.put(itm8, 0);
            }
            sharedCodes.forEach((our, number) -> {
                if (count == Integer.MAX_VALUE) {
                    exact.merge(our, number, Math::max);
                } else {
                    near.merge(our, count, Math::max);
                }
            });
        });
    }

    private static int shared(String first, String second) {
        int count = 0;
        while (count < first.length() && count < second.length() && first.charAt(count) == second.charAt(count)) {
            count++;
        }
        return count;
    }

    /**
     * Czy kod ma ten sam początek (prefiks firmy GS1, co najmniej {@value #PRODUCER_DIGITS} cyfr) co któryś kod
     * artykułu: kod tego samego producenta.
     */
    @Transactional(readOnly = true)
    public boolean sameProducer(UUID storeId, Product product, String ean) {
        if (ScaleCode.isProducerTemplate(ean)) {
            return sameScaleFamily(storeId, ean.strip().replaceFirst("^0+", "")).stream()
                    .anyMatch(match -> match.itm8().equals(product.getItm8()));
        }
        String key = thirteen(ean);
        if (key.length() != EAN_LENGTH) {
            return false;
        }
        List<String> codes = new ArrayList<>();
        if (product.getEan() != null) {
            codes.add(product.getEan());
        }
        productCodes.findCurrentByItm8s(storeId, List.of(product.getItm8())).forEach(code -> codes.add(code.getEan()));
        return codes.stream().map(ProductCodeLinkService::thirteen)
                .anyMatch(code -> code.length() == EAN_LENGTH && isOfficial(code)
                        && code.regionMatches(0, key, 0, PRODUCER_DIGITS));
    }

    /**
     * Czy kod ma początek, którego używa marka artykułu: producent po zmianie numeracji ma nowy prefiks, więc
     * {@link #sameProducer} go nie pozna. Potwierdzają to inne artykuły tej marki z najnowszego raportu: co najmniej
     * {@value #MIN_BRAND_SIBLINGS} i co najmniej połowa artykułów z tym początkiem kodu.
     */
    @Transactional(readOnly = true)
    public boolean brandProducer(UUID storeId, Product product, String ean) {
        String key = thirteen(ean);
        String brand = realBrand(product.getBrand());
        UUID newestReport = newestReport(storeId);
        if (brand == null || newestReport == null || key.length() != EAN_LENGTH || !isOfficial(key)) {
            return false;
        }
        String prefix = key.substring(0, PRODUCER_DIGITS);
        // Kod krótszy niż 13 cyfr jest w bazie bez zer, więc ten początek nie trafi w żaden artykuł.
        List<String> itm8s = products.findItm8sByCodePrefix(storeId, prefix, ProductSearch.codeRangeEnd(prefix));
        if (itm8s.size() < MIN_BRAND_SIBLINGS) {
            return false;
        }
        List<Product> siblings = products.findByStoreIdAndItm8In(storeId, itm8s).stream()
                .filter(other -> inReport(other, newestReport) && !other.getItm8().equals(product.getItm8()))
                .toList();
        long sameBrand = siblings.stream().map(other -> realBrand(other.getBrand()))
                .filter(other -> other != null && (other.startsWith(brand) || brand.startsWith(other))).count();
        return sameBrand >= MIN_BRAND_SIBLINGS && 2 * sameBrand >= siblings.size();
    }

    /**
     * Marka z kartoteki małymi literami, bez gwiazdek z początku („**KINGA PI”); puste, gdy pole ma coś innego niż
     * markę: numer gazetki („10 KAT”, „48 GAZ”), komplet („KOMPL”, „PZKOMPLEME”) albo skrót.
     */
    private static String realBrand(String raw) {
        String brand = raw == null ? "" : raw.replaceFirst("^[*\\s]+", "").strip().toLowerCase(Locale.ROOT);
        return brand.length() < MIN_BRAND_LETTERS || brand.matches("\\d.*|(pz)?kompl.*") ? null : brand;
    }

    private static String thirteen(String code) {
        String digits = code == null ? "" : code.replaceAll("\\D", "");
        return digits.length() < EAN_LENGTH ? "0".repeat(EAN_LENGTH - digits.length()) + digits
                : digits.replaceFirst("^0+(?=\\d{13}$)", "");
    }

    /**
     * Czy kod można dopiąć do artykułu; zwraca artykuł, a przeszkoda to wyjątek z powodem po polsku. Kod wagi
     * producenta tylko jako wzór (7 cyfr i zera).
     */
    @Transactional(readOnly = true)
    public Target check(UUID storeId, String itm8, String ean) {
        return check(storeId, itm8, ean, false, false);
    }

    /**
     * {@code moved}: kod przenosi się z innego artykułu, więc tamten nie blokuje dopięcia. Makro najpierw usuwa go
     * tam w Mercalys, a gdy osoba już to zrobiła (dane sklepu są sprzed tej zmiany), tylko dopina.
     */
    @Transactional(readOnly = true)
    public Target check(UUID storeId, String itm8, String ean, boolean moved) {
        return check(storeId, itm8, ean, false, moved);
    }

    /**
     * Dlaczego makro nie dopnie kodu do artykułu ({@code null} = dopnie). W przeciwieństwie do {@link #check} nie rzuca
     * wyjątku, więc nie wycofuje transakcji, w której działa (podgląd dostawy).
     */
    @Transactional(readOnly = true)
    public String obstacle(UUID storeId, String itm8, String rawEan) {
        try {
            String ean = linkCode(rawEan);
            check(storeId, itm8, ean);
            return links.findActiveByEans(storeId, List.of(ean)).stream().filter(link -> link.getDoneAt() == null)
                    .findFirst().map(link -> waiting(ean, link))
                    .orElse(null);
        } catch (ApiException e) {
            return e.getMessage();
        }
    }

    /** {@code storeCode}: wolny kod 24 sklepu, który serwer sam dopina do artykułu na prośbę o kod PLU. */
    private Target check(UUID storeId, String itm8, String ean, boolean storeCode, boolean moved) {
        if (!isOfficial(ean) && !ScaleCode.isProducerTemplate(ean) && !(storeCode && ScaleCode.isStoreCode(ean))) {
            throw ApiException.badRequest("Kod " + ean + " to kod wagi albo sklepu (zaczyna się od 2). "
                    + "Takiego kodu nie dopina się do artykułu");
        }
        String code = itm8.strip();
        String padded = code.length() < ITM8_LENGTH ? "0".repeat(ITM8_LENGTH - code.length()) + code : code;
        Product product = products.findByStoreIdAndItm8(storeId, padded).orElse(null);
        Target target = product != null ? Target.of(product) : newArticle(storeId, code);
        if (target == null) {
            throw ApiException.notFound("W kartotece nie ma artykułu " + code);
        }
        if (product != null && !inReport(product, newestReport(storeId))) {
            throw ApiException.conflict("Artykułu " + product.getName()
                    + " nie ma w najnowszym raporcie kartoteki (usunięty w Mercalys)");
        }
        if (!storeCode) {
            drafts.findPendingByEans(storeId, List.of(key(ean))).stream().findFirst().ifPresent(draft -> {
                throw ApiException.conflict("Kod " + ean + " jest głównym kodem świeżo założonego artykułu "
                        + draft.getName());
            });
        }
        for (CodeOwner owner : owners(storeId, ean)) {
            boolean own = owner.itm8().equals(padded);
            if (moved && !own) {
                continue;
            }
            throw ApiException.conflict(own
                    ? "Kod " + ean + " jest już przy artykule " + owner.name()
                    : "Kod " + ean + " ma już inny artykuł: " + owner.name() + " (ITM8 " + owner.itm8() + ")");
        }
        return target;
    }

    /**
     * Usunięcie kodu z artykułu. {@code priority}: to jego kod priorytetowy, więc priorytet przejdzie na
     * {@code newPriority}; {@code only}: innego zwykłego kodu artykuł nie ma, więc kodu nie da się usunąć bez artykułu.
     * {@code others}: pozostałe zwykłe kody, kandydaci na priorytetowy. {@code stock} z kartoteki ({@code null} =
     * nieznany).
     */
    public record RemovalPlan(Target article, String ean, boolean priority, String newPriority, boolean only,
            List<String> others, BigDecimal stock) {
    }

    /**
     * Co się stanie przy usunięciu kodu {@code rawEan}; nic nie zapisuje. {@code itm8} (albo EAN świeżo założonego)
     * wskazuje artykuł, gdy kod ma ich kilka; puste = jedyny artykuł z tym kodem. Kod może być też wagi albo
     * promocyjny: takie nie dostają priorytetu.
     */
    @Transactional(readOnly = true)
    public RemovalPlan removalPlan(UUID storeId, String rawEan, String itm8) {
        String digits = rawEan == null ? "" : rawEan.replaceAll("\\s", "");
        if (!digits.matches("\\d{4,14}")) {
            throw ApiException.badRequest("Podaj kod EAN do usunięcia (same cyfry)");
        }
        String ean = thirteen(digits);
        Target article = removalArticle(storeId, ean, itm8 == null || itm8.isBlank() ? null : itm8.strip());
        String key = key(ean);
        Set<String> removed = new HashSet<>();
        Map<String, Boolean> codes = new LinkedHashMap<>();
        LocalDateTime report = imports.findNewestReportGeneratedAt(storeId).orElse(null);
        for (ProductCodeLink link : links.findActiveByItm8(storeId, article.itm8())) {
            if (link.isRemoval() && (link.getDoneAt() == null || after(link.getDoneAt(), report))) {
                removed.add(key(link.getEan()));
            } else if (!link.isRemoval() && link.getDoneAt() != null && link.getPriceFactor() == null
                    && (article.isNew() || after(link.getDoneAt(), report))) {
                codes.putIfAbsent(key(link.getEan()), false);
            }
        }
        productCodes.findCurrentByItm8s(storeId, List.of(article.itm8())).stream()
                .filter(code -> code.getPriceFactor() == null || code.getPriceFactor().compareTo(BigDecimal.ONE) >= 0)
                .sorted(Comparator.comparing((ProductCode code) -> !code.isPrio()).thenComparing(ProductCode::getEan))
                .forEach(code -> codes.merge(key(code.getEan()), code.isPrio(), Boolean::logicalOr));
        String main = article.isNew() ? article.articleEan() : article.product().getEan();
        if (main != null && !main.isBlank()) {
            codes.merge(key(main), codes.values().stream().noneMatch(prio -> prio), Boolean::logicalOr);
        }
        if (removed.contains(key)) {
            throw ApiException.conflict("Usunięcie kodu " + ean + " jest już zlecone");
        }
        boolean priority = Boolean.TRUE.equals(codes.get(key));
        // Priorytet dostaje najpierw zwykły EAN z opakowania, potem kod wagi.
        List<String> others = codes.keySet().stream().filter(code -> !code.equals(key) && !removed.contains(code))
                .sorted(Comparator.comparing((String code) -> !isOfficial(thirteen(code)))).toList();
        if (article.isNew() && key.equals(key(main)) && !others.isEmpty()) {
            // Raport kartoteki dopasowuje świeży artykuł po tym kodzie.
            throw ApiException.conflict("Kod " + ean + " to główny kod artykułu " + article.name()
                    + ", którego nie ma jeszcze w raporcie kartoteki. Usuniesz go po następnym raporcie");
        }
        return new RemovalPlan(article, ean, priority, priority && !others.isEmpty() ? thirteen(others.getFirst())
                : null, others.isEmpty(), others, article.isNew() ? null : article.product().getStock());
    }

    /** Kody, na które makro może przenieść priorytet z usuwanego; najpierw te z opakowania. */
    @Transactional(readOnly = true)
    public List<String> priorityCandidates(UUID storeId, String itm8, ProductCodeLink removal) {
        Set<String> skipped = links.findActiveByItm8(storeId, itm8).stream()
                .filter(link -> link.isRemoval() && link.getDoneAt() == null).map(link -> key(link.getEan()))
                .collect(Collectors.toCollection(HashSet::new));
        skipped.add(key(removal.getEan()));
        Set<String> found = new java.util.LinkedHashSet<>();
        baseCodes(storeId, itm8).forEach(code -> found.add(key(code.getEan())));
        products.findByStoreIdAndItm8(storeId, itm8).map(Product::getEan).filter(ean -> !ean.isBlank())
                .ifPresent(ean -> found.add(key(ean)));
        links.findActiveByItm8(storeId, itm8).stream().filter(link -> !link.isRemoval() && link.getDoneAt() != null
                && link.getPriceFactor() == null).forEach(link -> found.add(key(link.getEan())));
        if (removal.getArticleEan() != null) {
            found.add(key(removal.getArticleEan()));
        }
        return found.stream().filter(code -> !skipped.contains(code))
                .sorted(Comparator.comparing((String code) -> !isOfficial(thirteen(code)))).toList();
    }

    private Target removalArticle(UUID storeId, String ean, String itm8) {
        List<CodeOwner> found = owners(storeId, ean);
        String wanted = itm8 == null ? null : thirteen(itm8);
        if (wanted != null && found.stream().noneMatch(owner -> owner.itm8().equals(wanted))) {
            // Osoba mogła podać artykuł jego EAN-em, a nie ITM8.
            String owner = owners(storeId, wanted).stream().map(CodeOwner::itm8)
                    .filter(one -> found.stream().anyMatch(other -> other.itm8().equals(one))).findFirst().orElse(null);
            if (owner != null) {
                return Target.of(products.findByStoreIdAndItm8(storeId, owner).orElseThrow());
            }
        } else if (wanted != null) {
            return Target.of(products.findByStoreIdAndItm8(storeId, wanted)
                    .orElseThrow(() -> ApiException.notFound("W kartotece nie ma artykułu " + itm8)));
        }
        if (wanted == null && found.size() > 1) {
            throw ApiException.conflict("Kod " + ean + " ma kilka artykułów: " + found.stream()
                    .map(owner -> owner.name() + " (ITM8 " + owner.itm8() + ")").collect(Collectors.joining(", "))
                    + ". Podaj, z którego go usunąć");
        }
        if (wanted == null && found.size() == 1) {
            String owner = found.getFirst().itm8();
            return Target.of(products.findByStoreIdAndItm8(storeId, owner).orElseThrow(() -> ApiException
                    .notFound("Artykułu " + owner + " z kodem " + ean + " nie ma w kartotece")));
        }
        // Świeżo założony artykuł: jego główny kod albo kod dopięty mu już przez makro.
        Target created = newArticle(storeId, ean);
        if (created == null) {
            created = links.findActiveByEans(storeId, List.of(ean)).stream()
                    .filter(link -> !link.isRemoval() && link.getDoneAt() != null && link.getArticleEan() != null)
                    .findFirst().map(link -> newArticle(storeId, link.getArticleEan())).orElse(null);
        }
        if (created != null && (wanted == null || created.itm8().equals(wanted))) {
            return created;
        }
        throw ApiException.notFound("Kodu " + ean + (wanted == null ? " nie ma przy żadnym artykule sklepu"
                : " nie ma przy tym artykule"));
    }

    private static boolean after(Instant done, LocalDateTime report) {
        return report == null || done.isAfter(report.atZone(StoreTime.ZONE).toInstant());
    }

    /** Zlecenie usunięcia kodu; makro rusza osobno. Jedyny kod artykułu zostaje: usuwa się wtedy cały artykuł. */
    @Transactional
    public ProductCodeLink createRemoval(UUID storeId, String itm8, String rawEan, UUID userId) {
        RemovalPlan plan = removalPlan(storeId, rawEan, itm8);
        if (plan.only()) {
            throw ApiException.conflict("Kod " + plan.ean() + " to jedyny kod artykułu " + plan.article().name()
                    + ". Bez niego artykuł nie może zostać, więc trzeba usunąć cały artykuł");
        }
        requireFree(storeId, plan.ean(), null);
        return links.saveAndFlush(ProductCodeLink.removal(storeId, plan.article().itm8(), plan.ean(),
                plan.article().name(), plan.article().articleEan(), users.getReferenceById(userId)));
    }

    /** Artykuł założony po ostatnim raporcie kartoteki, po swoim EAN-ie; {@code null}, gdy takiego nie ma. */
    @Transactional(readOnly = true)
    public Target newArticle(UUID storeId, String ean) {
        String digits = ean == null ? "" : ean.replaceAll("\\D", "");
        return digits.isEmpty() ? null : drafts.findPendingByEans(storeId, List.of(key(digits))).stream().findFirst()
                .map(Target::of).orElse(null);
    }

    /**
     * Artykuły założone w Mercalys, których nie ma jeszcze w raporcie kartoteki, pasujące do zapytania: EAN albo
     * wszystkie słowa w nazwie i marce.
     */
    @Transactional(readOnly = true)
    public List<Target> newArticles(UUID storeId, String query) {
        String text = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        if (text.isEmpty()) {
            return List.of();
        }
        List<String> words = List.of(text.split("\\s+"));
        return drafts.findPending(storeId).stream().filter(draft -> {
            String name = ((draft.getName() == null ? "" : draft.getName()) + " "
                    + (draft.getBrand() == null ? "" : draft.getBrand())).toLowerCase(Locale.ROOT);
            return key(draft.getEan()).equals(key(text)) || words.stream().allMatch(name::contains);
        }).limit(SIMILAR_LIMIT).map(Target::of).toList();
    }

    /** Artykuł, który ma kod teraz, inny niż {@code itm8}; {@code null}, gdy żaden. */
    @Transactional(readOnly = true)
    public CodeOwner otherOwner(UUID storeId, String itm8, String ean) {
        return owners(storeId, ean).stream().filter(owner -> !owner.itm8().equals(itm8)).findFirst().orElse(null);
    }

    /** Zlecenia sklepu: najpierw czekające, potem dopięte. */
    @Transactional(readOnly = true)
    public List<ProductCodeLinkResponse> list(UUID storeId) {
        return responses(storeId, links.findActive(storeId, Limit.of(LIST_LIMIT)));
    }

    /** Najnowsze zlecenie każdego z kodów (klucz: EAN na 13 cyfrach), bez anulowanych. */
    @Transactional(readOnly = true)
    public Map<String, ProductCodeLinkResponse> byEans(UUID storeId, Collection<String> eans) {
        if (eans.isEmpty()) {
            return Map.of();
        }
        return byEans(storeId, eans, false);
    }

    /** Najnowsze zlecenie usunięcia każdego z kodów, bez anulowanych. */
    @Transactional(readOnly = true)
    public Map<String, ProductCodeLinkResponse> removalsByEans(UUID storeId, Collection<String> eans) {
        return eans.isEmpty() ? Map.of() : byEans(storeId, eans, true);
    }

    private Map<String, ProductCodeLinkResponse> byEans(UUID storeId, Collection<String> eans, boolean removal) {
        Map<String, ProductCodeLinkResponse> result = new LinkedHashMap<>();
        responses(storeId, links.findActiveByEans(storeId, eans).stream()
                .filter(link -> link.isRemoval() == removal).toList())
                .forEach(link -> result.putIfAbsent(link.ean(), link));
        return result;
    }

    /** Zlecenie dopięcia; makro rusza osobno ({@code ProductCodeLinkMacroService.start}). */
    @Transactional
    public ProductCodeLink create(UUID storeId, String itm8, String rawEan, boolean noDeposit, UUID userId) {
        return create(storeId, itm8, rawEan, noDeposit, null, null, false, userId);
    }

    /**
     * Zlecenie z opakowaniem ({@code salePack}) i współczynnikiem ceny kodu promocyjnego ({@code priceFactor}); kod
     * promocyjny musi mieć współczynnik zgodny ze swoim początkiem (30… = 0,7). {@code moved}: jak w {@link #check}.
     */
    @Transactional
    public ProductCodeLink create(UUID storeId, String itm8, String rawEan, boolean noDeposit, BigDecimal salePack,
            BigDecimal priceFactor, boolean moved, UUID userId) {
        String ean = linkCode(rawEan);
        Target product = check(storeId, itm8, ean, moved);
        BigDecimal factor = priceFactor == null || priceFactor.compareTo(BigDecimal.ONE) >= 0 ? null
                : priceFactor.setScale(3, RoundingMode.HALF_UP);
        if (factor != null && factor.compareTo(factor(Integer.parseInt(ean.substring(0, 2)))) != 0) {
            throw ApiException.badRequest("Kod promocyjny " + ean + " ma współczynnik ceny "
                    + factor(Integer.parseInt(ean.substring(0, 2))).stripTrailingZeros().toPlainString()
                    + " (obniżka o " + ean.substring(0, 2) + "%), a nie " + factor.stripTrailingZeros().toPlainString());
        }
        requireFree(storeId, ean, null);
        CodeOwner owner = moved ? otherOwner(storeId, product.itm8(), ean) : null;
        return links.saveAndFlush(new ProductCodeLink(storeId, product.itm8(), ean, product.name(), noDeposit,
                salePack == null ? null : salePack.setScale(3, RoundingMode.HALF_UP), factor,
                owner == null ? null : owner.itm8(), product.articleEan(), users.getReferenceById(userId)));
    }

    /**
     * Wolny kod 24 sklepu do dopięcia artykułowi, który ma dostać kod PLU, a kodu 24 nie ma. Opakowanie 1 i kaucja
     * kodu priorytetowego jak przy każdym dopięciu.
     */
    @Transactional
    public ProductCodeLink createStoreCode(UUID storeId, String itm8, String ean, UUID userId) {
        String code = "0".repeat(Math.max(0, EAN_LENGTH - ean.strip().length())) + ean.strip();
        Target product = check(storeId, itm8, code, true, false);
        requireFree(storeId, code, null);
        return links.saveAndFlush(new ProductCodeLink(storeId, product.itm8(), code, product.name(), false, null,
                null, null, product.articleEan(), users.getReferenceById(userId)));
    }

    /** Współczynnik ceny kodu promocyjnego: obniżka o {@code percent}% (30 → 0,7). */
    public static BigDecimal factor(int percent) {
        return BigDecimal.valueOf(100 - percent).movePointLeft(2).setScale(3, RoundingMode.UNNECESSARY);
    }

    /** Kod promocyjny: dwie pierwsze cyfry to procent obniżki, potem cyfry 3-12 kodu bazowego i nowa cyfra kontrolna. */
    public static String promoCode(String baseEan, int percent) {
        if (percent < MIN_PERCENT || percent > MAX_PERCENT || percent / 10 == 2) {
            throw ApiException.badRequest("Kod promocyjny może mieć obniżkę od " + MIN_PERCENT + " do " + MAX_PERCENT
                    + "%, bez 20-29% (kod zaczynałby się od 2 jak kod wagi albo sklepu)");
        }
        String body = "%02d".formatted(percent) + baseEan.substring(2, EAN_LENGTH - 1);
        return body + checkDigit(body);
    }

    /**
     * Losowy poprawny EAN-13 dla artykułu, któremu zabiera się jedyny kod. Początek 17 nie jest przydzielony żadnemu
     * krajowi GS1, więc takiego kodu nie ma na żadnym opakowaniu.
     */
    static String spareCode() {
        String body = "17" + "%010d".formatted(ThreadLocalRandom.current().nextLong(10_000_000_000L));
        return body + checkDigit(body);
    }

    /** Cyfra kontrolna EAN-13 dla 12 cyfr. */
    static int checkDigit(String twelve) {
        int sum = 0;
        for (int i = 0; i < twelve.length(); i++) {
            sum += (twelve.charAt(i) - '0') * (i % 2 == 0 ? 1 : 3);
        }
        return (10 - sum % 10) % 10;
    }

    /**
     * Opakowania kodów artykułu (bez kodów promocyjnych), od kodu priorytetowego; jedno albo żadne = nie ma wyboru.
     * Brak opakowania w multikodach liczy się jak 1.
     */
    @Transactional(readOnly = true)
    public List<PackOption> packs(UUID storeId, String itm8) {
        Map<BigDecimal, PackOption> result = new LinkedHashMap<>();
        for (ProductCode code : baseCodes(storeId, itm8)) {
            result.putIfAbsent(pack(code), new PackOption(pack(code), code.getEan(), code.getName()));
        }
        return List.copyOf(result.values());
    }

    /**
     * Kody promocyjne artykułu o kodzie {@code rawCode} (EAN artykułu albo ITM8) dla obniżek {@code percents}. Gdy kody
     * artykułu mają różne opakowania, {@code pack} wybiera kod, z którego powstają (bez niego plan ma tylko opcje).
     */
    @Transactional(readOnly = true)
    public PromoPlan promoPlan(UUID storeId, String rawCode, List<Integer> percents, BigDecimal pack) {
        Target product = article(storeId, rawCode);
        if (!product.isNew() && !inReport(product.product(), newestReport(storeId))) {
            throw ApiException.conflict("Artykułu " + product.name()
                    + " nie ma w najnowszym raporcie kartoteki (usunięty w Mercalys)");
        }
        List<ProductCode> codes = baseCodes(storeId, product.itm8());
        List<PackOption> packs = packs(storeId, product.itm8());
        ProductCode base;
        if (pack == null) {
            if (packs.size() > 1) {
                return new PromoPlan(product, null, null, packs, List.of());
            }
            base = codes.isEmpty() ? null : codes.getFirst();
        } else {
            base = codes.stream().filter(code -> pack(code).compareTo(pack) == 0).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("Artykuł " + product.name()
                            + " nie ma kodu z opakowaniem " + pack.stripTrailingZeros().toPlainString()));
        }
        String baseEan = base != null ? base.getEan()
                : product.isNew() ? product.articleEan() : product.product().getEan();
        String digits = baseEan == null ? "" : baseEan.strip().replaceFirst("^0+(?=\\d{13}$)", "");
        if (digits.length() != EAN_LENGTH || !isOfficial(digits)) {
            throw ApiException.conflict("Kod " + (baseEan == null ? "artykułu" : baseEan.strip()) + " artykułu "
                    + product.name() + " nie jest 13-cyfrowym EAN-em, więc nie powstaną z niego kody promocyjne");
        }
        List<Integer> asked = percents == null || percents.isEmpty() ? DEFAULT_PERCENTS
                : percents.stream().distinct().sorted().toList();
        List<String> eans = asked.stream().map(percent -> promoCode(digits, percent)).toList();
        Map<String, List<CodeOwner>> owners = owners(storeId, eans);
        Map<String, ProductCodeLinkResponse> waiting = byEans(storeId, eans);
        List<PromoCode> result = new ArrayList<>();
        for (int i = 0; i < asked.size(); i++) {
            String ean = eans.get(i);
            List<CodeOwner> found = owners.getOrDefault(key(ean), List.of());
            ProductCodeLinkResponse link = waiting.get(ean);
            PromoState state;
            String owner = null;
            if (found.stream().anyMatch(other -> other.itm8().equals(product.itm8()))) {
                state = PromoState.PRESENT;
            } else if (!found.isEmpty()) {
                state = PromoState.OTHER_ARTICLE;
                owner = found.getFirst().name() + " (ITM8 " + found.getFirst().itm8() + ")";
            } else if (link != null && link.status() != Status.DONE) {
                state = PromoState.WAITING;
                owner = link.name();
            } else {
                state = PromoState.NEW;
            }
            result.add(new PromoCode(ean, asked.get(i), factor(asked.get(i)), state, owner));
        }
        return new PromoPlan(product, digits, base == null ? null : pack(base), List.of(), result);
    }

    /**
     * Artykuł po kodzie zeskanowanym z półki albo z opakowania: jak {@link #article}, a kod wagi z wagą albo ceną paczki
     * w środku (od 2, 13 cyfr) szuka się po jego wzorze: pierwszych 7 cyfrach i zerach. Pełny ITM8 z naszych danych
     * (13 cyfr z zerami) wygrywa z czyimś krótkim EAN-em o tych samych cyfrach.
     */
    @Transactional(readOnly = true)
    public Target scanned(UUID storeId, String rawCode) {
        String code = rawCode == null ? "" : rawCode.replaceAll("\\s", "");
        if (code.matches("000\\d{10}")) {
            Product product = products.findByStoreIdAndItm8(storeId, code).orElse(null);
            if (product != null) {
                return Target.of(product);
            }
        }
        if (code.matches("2\\d{12}")) {
            List<CodeOwner> found = owners(storeId, code);
            if (found.isEmpty()) {
                found = owners(storeId, code.substring(0, ScaleCode.TEMPLATE_DIGITS)
                        + "0".repeat(EAN_LENGTH - ScaleCode.TEMPLATE_DIGITS));
            }
            if (found.size() == 1) {
                return products.findByStoreIdAndItm8(storeId, found.getFirst().itm8()).map(Target::of).orElseThrow();
            }
        }
        return article(storeId, code);
    }

    /** Artykuł po kodzie z kartoteki albo multikodów, a bez takiego kodu po ITM8. */
    private Target article(UUID storeId, String rawCode) {
        String code = rawCode == null ? "" : rawCode.replaceAll("\\s", "");
        if (!code.matches("\\d{1,14}")) {
            throw ApiException.badRequest("Podaj EAN albo ITM8 artykułu (same cyfry)");
        }
        List<String> valid = LabelBarcodes.valid(List.of(code));
        if (!valid.isEmpty()) {
            List<CodeOwner> found = owners(storeId, List.of(code)).getOrDefault(key(code), List.of());
            if (found.size() > 1) {
                throw ApiException.conflict("Kod " + code + " ma kilka artykułów: " + found.stream()
                        .map(owner -> owner.name() + " (ITM8 " + owner.itm8() + ")").collect(Collectors.joining(", "))
                        + ". Podaj ITM8");
            }
            if (found.size() == 1) {
                return Target.of(products.findByStoreIdAndItm8(storeId, found.getFirst().itm8()).orElseThrow());
            }
            Target created = newArticle(storeId, code);
            if (created != null) {
                return created;
            }
        }
        String padded = code.length() < ITM8_LENGTH ? "0".repeat(ITM8_LENGTH - code.length()) + code : code;
        return products.findByStoreIdAndItm8(storeId, padded).map(Target::of)
                .orElseThrow(() -> ApiException.notFound("Kodu " + code + " nie ma przy żadnym artykule sklepu"));
    }

    /** Kody artykułu, z których mogą powstać kody promocyjne: bez kodów promocyjnych, kod priorytetowy pierwszy. */
    private List<ProductCode> baseCodes(UUID storeId, String itm8) {
        return productCodes.findCurrentByItm8s(storeId, List.of(itm8)).stream()
                .filter(code -> code.getPriceFactor() == null || code.getPriceFactor().compareTo(BigDecimal.ONE) >= 0)
                .sorted(Comparator.comparing((ProductCode code) -> !code.isPrio()).thenComparing(ProductCode::getEan))
                .toList();
    }

    private static BigDecimal pack(ProductCode code) {
        return code.getSalePack() == null || code.getSalePack().signum() <= 0 ? BigDecimal.ONE.setScale(3)
                : code.getSalePack().setScale(3, RoundingMode.HALF_UP);
    }

    @Transactional(readOnly = true)
    public ProductCodeLinkResponse get(UUID storeId, UUID id) {
        return response(storeId, find(storeId, id));
    }

    /** Osoba dopisała (albo usunęła) kod w Mercalys; raport multikodów potwierdzi to później. */
    @Transactional
    public ProductCodeLinkResponse markDone(UUID storeId, UUID id, UUID userId) {
        ProductCodeLink link = active(storeId, id);
        // Makro, które czeka w kolejce albo trwa, już tego kodu nie rozlicza.
        link.queued(null);
        link.done(users.getReferenceById(userId));
        events.publishEvent(new Settled(storeId, List.of(link.getId()), Map.of()));
        return response(storeId, link);
    }

    @Transactional
    public ProductCodeLinkResponse markWaiting(UUID storeId, UUID id) {
        ProductCodeLink link = active(storeId, id);
        requireFree(storeId, link.getEan(), id);
        link.undone();
        return response(storeId, link);
    }

    @Transactional
    public void cancel(UUID storeId, UUID id, UUID userId) {
        ProductCodeLink link = find(storeId, id);
        link.queued(null);
        link.cancel(users.getReferenceById(userId));
    }

    @Transactional
    public ProductCodeLinkResponse restore(UUID storeId, UUID id) {
        ProductCodeLink link = find(storeId, id);
        if (link.getCancelledAt() != null) {
            if (link.getDoneAt() == null) {
                requireFree(storeId, link.getEan(), id);
            }
            link.restore();
        }
        return response(storeId, link);
    }

    /**
     * Na ten sam kod nie może czekać drugie zlecenie. Zlecenie potwierdzone wcześniej raportem zamykamy, żeby kod,
     * który potem zniknął z artykułu, dało się dopiąć jeszcze raz.
     */
    private void requireFree(UUID storeId, String ean, UUID except) {
        List<ProductCodeLink> waiting = links.findActiveByEans(storeId, List.of(ean)).stream()
                .filter(link -> link.getDoneAt() == null && !link.getId().equals(except))
                .toList();
        for (ProductCodeLink link : waiting) {
            if (!confirmed(link, owners(storeId, List.of(ean)))) {
                throw ApiException.conflict(waiting(ean, link));
            }
            link.done(null);
        }
        links.flush();
    }

    private static String waiting(String ean, ProductCodeLink link) {
        return "Kod " + ean + (link.isRemoval() ? " czeka już na usunięcie z artykułu "
                : " czeka już na dopięcie do artykułu ") + link.getName();
    }

    private List<ProductCodeLinkResponse> responses(UUID storeId, List<ProductCodeLink> found) {
        Map<String, List<CodeOwner>> owners = owners(storeId, found.stream().map(ProductCodeLink::getEan).toList());
        List<ProductCodeLinkResponse> result = new ArrayList<>();
        for (ProductCodeLink link : found) {
            boolean confirmed = confirmed(link, owners);
            result.add(mapper.toResponse(link, status(link, confirmed), confirmed));
        }
        return result;
    }

    private static Status status(ProductCodeLink link, boolean confirmed) {
        if (confirmed || link.getDoneAt() != null) {
            return Status.DONE;
        }
        if (link.getNoArticleAt() != null) {
            return Status.NO_ARTICLE;
        }
        return link.getFailure() != null && link.getJobId() == null ? Status.FAILED : Status.WAITING;
    }

    private ProductCodeLinkResponse response(UUID storeId, ProductCodeLink link) {
        return responses(storeId, List.of(link)).getFirst();
    }

    private static boolean confirmed(ProductCodeLink link, Map<String, List<CodeOwner>> owners) {
        if (link.isRemoval()) {
            // Świeżo założonego artykułu nie ma jeszcze w danych: o usunięciu mówi tylko makro.
            return link.getArticleEan() == null && owners.getOrDefault(key(link.getEan()), List.of()).stream()
                    .noneMatch(owner -> owner.itm8().equals(link.getItm8()));
        }
        return owners.getOrDefault(key(link.getEan()), List.of()).stream()
                // Nowy artykuł dostał ITM8 dopiero w raporcie: kod był wolny, więc ma go teraz właśnie on.
                .anyMatch(owner -> link.getArticleEan() != null ? !owner.itm8().equals(link.getMovedFromItm8())
                        : owner.itm8().equals(link.getItm8()));
    }

    private Map<String, List<CodeOwner>> owners(UUID storeId, Collection<String> eans) {
        if (eans.isEmpty()) {
            return Map.of();
        }
        Set<String> keys = new HashSet<>();
        eans.forEach(ean -> keys.add(key(ean)));
        UUID newestReport = newestReport(storeId);
        // Sklep bez kartoteki: pusty import nie pasuje do żadnego artykułu, zostają same multikody.
        List<ProductCodeLinkRepository.Owner> found = links.findOwners(storeId, keys,
                newestReport == null ? new UUID(0, 0) : newestReport);
        if (found.isEmpty()) {
            return Map.of();
        }
        // Kod usunięty makrem zostaje w kartotece do następnego raportu, a w programie sklepu go już nie ma.
        LocalDateTime report = imports.findNewestReportGeneratedAt(storeId).orElse(null);
        Set<String> gone = links.findDoneRemovals(storeId, keys.stream().map(ProductCodeLinkService::thirteen)
                .toList()).stream().filter(link -> after(link.getDoneAt(), report))
                .map(link -> key(link.getEan()) + " " + link.getItm8()).collect(Collectors.toSet());
        return found.stream().filter(row -> !gone.contains(row.getEanKey() + " " + row.getItm8()))
                .collect(Collectors.groupingBy(ProductCodeLinkRepository.Owner::getEanKey,
                        Collectors.mapping(row -> new CodeOwner(row.getItm8(), row.getName()), Collectors.toList())));
    }

    private UUID newestReport(UUID storeId) {
        return imports.findNewestReportIds(storeId, Limit.of(1)).stream().findFirst().orElse(null);
    }

    private static boolean inReport(Product product, UUID newestReport) {
        return newestReport != null && product.getLastSeenImport() != null
                && newestReport.equals(product.getLastSeenImport().getId());
    }

    private ProductCodeLink active(UUID storeId, UUID id) {
        ProductCodeLink link = find(storeId, id);
        if (link.getCancelledAt() != null) {
            throw ApiException.conflict("To zlecenie jest anulowane");
        }
        return link;
    }

    private ProductCodeLink find(UUID storeId, UUID id) {
        return links.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego zlecenia dopięcia kodu"));
    }

    private static String key(String ean) {
        String stripped = ean.strip().replaceFirst("^0+", "");
        return stripped.isEmpty() ? "0" : stripped;
    }
}
