package com.intermanage.backend.product.service;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.PairEan;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.plucard.component.LabelBarcodes;
import com.intermanage.backend.product.dto.ProductCodeLinkResponse;
import com.intermanage.backend.product.dto.ProductCodeLinkResponse.Status;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCode;
import com.intermanage.backend.product.entity.ProductCodeLink;
import com.intermanage.backend.product.mapper.ProductCodeLinkMapper;
import com.intermanage.backend.product.repository.ProductCodeLinkRepository;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductImportRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.repository.ProductSearch;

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

    /** Artykuł, który ma teraz ten kod. */
    public record CodeOwner(String itm8, String name) {
    }

    /** Artykuł z kodem tego samego producenta: wspólne pierwsze cyfry i liczba kodów artykułu (dużo = MIX). */
    public record SimilarCode(String itm8, String name, String brand, int sharedDigits, long codes) {
    }

    private final ProductCodeLinkRepository links;
    private final ProductRepository products;
    private final ProductCodeRepository productCodes;
    private final ProductImportRepository imports;
    private final AppUserRepository users;
    private final ProductCodeLinkMapper mapper;

    public ProductCodeLinkService(ProductCodeLinkRepository links, ProductRepository products,
            ProductCodeRepository productCodes, ProductImportRepository imports, AppUserRepository users,
            ProductCodeLinkMapper mapper) {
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

    /** Czy kod można dopiąć do artykułu; zwraca artykuł, a przeszkoda to wyjątek z powodem po polsku. */
    @Transactional(readOnly = true)
    public Product check(UUID storeId, String itm8, String ean) {
        if (!isOfficial(ean)) {
            throw ApiException.badRequest("Kod " + ean + " to kod wagi albo sklepu (zaczyna się od 2). "
                    + "Takiego kodu nie dopina się do artykułu");
        }
        String code = itm8.strip();
        String padded = code.length() < ITM8_LENGTH ? "0".repeat(ITM8_LENGTH - code.length()) + code : code;
        Product product = products.findByStoreIdAndItm8(storeId, padded)
                .orElseThrow(() -> ApiException.notFound("W kartotece nie ma artykułu " + code));
        if (!inReport(product, newestReport(storeId))) {
            throw ApiException.conflict("Artykułu " + product.getName()
                    + " nie ma w najnowszym raporcie kartoteki (usunięty w Mercalys)");
        }
        for (CodeOwner owner : owners(storeId, ean)) {
            throw ApiException.conflict(owner.itm8().equals(padded)
                    ? "Kod " + ean + " jest już przy artykule " + owner.name()
                    : "Kod " + ean + " ma już inny artykuł: " + owner.name() + " (ITM8 " + owner.itm8() + ")");
        }
        return product;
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
        Map<String, ProductCodeLinkResponse> result = new LinkedHashMap<>();
        responses(storeId, links.findActiveByEans(storeId, eans))
                .forEach(link -> result.putIfAbsent(link.ean(), link));
        return result;
    }

    /** Zlecenie dopięcia; makro rusza osobno ({@code ProductCodeLinkMacroService.start}). */
    @Transactional
    public ProductCodeLink create(UUID storeId, String itm8, String rawEan, boolean noDeposit, UUID userId) {
        String ean = normalize(rawEan);
        Product product = check(storeId, itm8, ean);
        requireFree(storeId, ean, null);
        return links.saveAndFlush(new ProductCodeLink(storeId, product.getItm8(), ean, product.getName(), noDeposit,
                users.getReferenceById(userId)));
    }

    @Transactional(readOnly = true)
    public ProductCodeLinkResponse get(UUID storeId, UUID id) {
        return response(storeId, find(storeId, id));
    }

    /** Osoba dopisała kod w Mercalys; raport multikodów potwierdzi to później. */
    @Transactional
    public ProductCodeLinkResponse markDone(UUID storeId, UUID id, UUID userId) {
        ProductCodeLink link = active(storeId, id);
        // Makro, które czeka w kolejce albo trwa, już tego kodu nie rozlicza.
        link.queued(null);
        link.done(users.getReferenceById(userId));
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
                throw ApiException.conflict("Kod " + ean + " czeka już na dopięcie do artykułu " + link.getName());
            }
            link.done(null);
        }
        links.flush();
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
        return owners.getOrDefault(key(link.getEan()), List.of()).stream()
                .anyMatch(owner -> owner.itm8().equals(link.getItm8()));
    }

    private Map<String, List<CodeOwner>> owners(UUID storeId, Collection<String> eans) {
        if (eans.isEmpty()) {
            return Map.of();
        }
        Set<String> keys = new HashSet<>();
        eans.forEach(ean -> keys.add(key(ean)));
        UUID newestReport = newestReport(storeId);
        // Sklep bez kartoteki: pusty import nie pasuje do żadnego artykułu, zostają same multikody.
        return links.findOwners(storeId, keys, newestReport == null ? new UUID(0, 0) : newestReport).stream()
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
