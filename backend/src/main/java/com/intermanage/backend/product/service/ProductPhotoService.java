package com.intermanage.backend.product.service;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.intermanage.backend.product.component.ProductPhotoLookup;
import com.intermanage.backend.product.dto.ProductPhotoResponse;
import com.intermanage.backend.product.entity.ExternalProductPhoto;
import com.intermanage.backend.product.repository.ArticleCodeRepository;
import com.intermanage.backend.product.repository.ArticleCodeRepository.CodeRow;
import com.intermanage.backend.product.service.OwnPhotoService.OwnPhoto;

/**
 * Zdjęcie produktu: własne, potem z portalu, na końcu z zapasowego źródła. Szuka po EAN-ie z dokumentu i kodach artykułu z kartoteki, w kolejności jak eMEA: podany EAN, główny EAN
 * artykułu, obowiązujące multikody, dawne pary EAN. Odczyt kodów bez transakcji, żeby zapytania do portalu nie
 * trzymały połączenia z bazą.
 */
@Service
public class ProductPhotoService {

    private static final int MAX_CODES = 8;

    private final ArticleCodeRepository codes;
    private final ProductPhotoLookup lookup;
    private final OwnPhotoService own;
    private final ProductPhotoStore store;

    public ProductPhotoService(ArticleCodeRepository codes, ProductPhotoLookup lookup, OwnPhotoService own,
            ProductPhotoStore store) {
        this.codes = codes;
        this.own = own;
        this.store = store;
        this.lookup = lookup;
    }

    public ProductPhotoResponse photo(UUID storeId, String ean, String itm8) {
        Set<String> candidates = new LinkedHashSet<>();
        add(candidates, ean);
        if (itm8 != null && !itm8.isBlank()) {
            List<CodeRow> rows = new ArrayList<>(codes.findCodes(storeId, itm8.strip()));
            rows.sort((a, b) -> Integer.compare(rank(a), rank(b)));
            for (CodeRow row : rows) {
                add(candidates, row.getEan());
            }
        }
        List<String> ordered = candidates.stream().limit(MAX_CODES).toList();
        Map<String, OwnPhoto> ours = own.current(ordered, storeId);
        for (String code : ordered) {
            OwnPhoto photo = ours.get(code);
            if (photo != null) {
                return new ProductPhotoResponse(photo.url(), photo.url(), code, photo.id(), null);
            }
        }
        return lookup.find(ordered)
                .map(photo -> new ProductPhotoResponse(photo.url(), photo.thumbnailUrl(), photo.code(), null, null))
                .orElseGet(() -> spare(ordered));
    }

    private ProductPhotoResponse spare(List<String> ordered) {
        Map<String, ExternalProductPhoto> found = store.external(ordered);
        return ordered.stream().map(found::get).filter(Objects::nonNull).findFirst()
                .map(photo -> new ProductPhotoResponse(photo.getUrl(), photo.getThumbnailUrl(), photo.getCode(), null,
                        photo.getSource()))
                .orElse(ProductPhotoResponse.NONE);
    }

    private static int rank(CodeRow row) {
        return switch (row.getSource()) {
            case "MAIN" -> 0;
            case "MULTICODE" -> Boolean.TRUE.equals(row.getCurrent()) ? 1 : 3;
            default -> 2;
        };
    }

    /**
     * Kod tak, jak go zna portal: same cyfry, EAN-8 zapisany w kartotece z zerami jako 8 cyfr, a kod z etykiety wagi
     * z zerem zamiast cyfry kontrolnej (jak eMEA).
     */
    static void add(Set<String> candidates, String raw) {
        String code = portalCode(raw);
        if (code != null) {
            candidates.add(code);
        }
    }

    /** Kod w postaci portalu (patrz {@link #add}); {@code null}, gdy to nie jest EAN. */
    static String portalCode(String raw) {
        if (raw == null) {
            return null;
        }
        String code = raw.strip();
        if (!code.matches("\\d{8,14}")) {
            return null;
        }
        String stripped = code.replaceFirst("^0+", "");
        if (stripped.length() == 8) {
            code = stripped;
        } else if (code.length() == 14 && code.startsWith("0")) {
            code = code.substring(1);
        }
        if (code.length() == 13 && code.matches("2[145789].*")) {
            code = code.substring(0, 12) + "0";
        }
        return code;
    }
}
