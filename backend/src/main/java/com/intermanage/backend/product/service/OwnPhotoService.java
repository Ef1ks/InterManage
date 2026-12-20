package com.intermanage.backend.product.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.component.UserImages;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.product.dto.ProductPhotoChangeResponse;
import com.intermanage.backend.product.entity.OwnProductPhoto;
import com.intermanage.backend.product.repository.ArticleCodeRepository;
import com.intermanage.backend.product.repository.OwnProductPhotoRepository;

/**
 * Własne zdjęcia produktów z telefonu i ze strony, zapisane przy głównym EAN-ie artykułu. Widzą je wszystkie sklepy,
 * a przy kodach sklepowych ({@link #storeCode}) tylko ten, który je dodał.
 */
@Service
public class OwnPhotoService {

    /** Zdjęcie kodu: id do usunięcia i adres pliku. */
    public record OwnPhoto(UUID id, String code, String url) {
    }

    private final OwnProductPhotoRepository photos;
    private final ArticleCodeRepository codes;
    private final UserImages images;

    public OwnPhotoService(OwnProductPhotoRepository photos, ArticleCodeRepository codes, UserImages images) {
        this.photos = photos;
        this.codes = codes;
        this.images = images;
    }

    /** Obowiązujące zdjęcia po kodzie (w postaci portalu); {@code storeId} pusty = bez kodów sklepowych. */
    @Transactional(readOnly = true)
    public Map<String, OwnPhoto> current(Collection<String> portalCodes, UUID storeId) {
        Map<String, OwnPhoto> result = new HashMap<>();
        if (!portalCodes.isEmpty()) {
            photos.findCurrent(portalCodes, storeId).forEach(photo -> result.put(photo.getCode(),
                    new OwnPhoto(photo.getId(), photo.getCode(),
                            images.url(photo.getStorageKey(), "/api/product-photos/" + photo.getId()))));
        }
        return result;
    }

    @Transactional
    public ProductPhotoChangeResponse upload(UUID storeId, String itm8, MultipartFile file, UUID userId) {
        String code = codes.findCodes(storeId, itm8.strip()).stream().filter(row -> "MAIN".equals(row.getSource()))
                .map(row -> Optional.ofNullable(ProductPhotoService.portalCode(row.getEan()))
                        .orElseThrow(() -> ApiException.conflict("Artykuł nie ma kodu EAN, więc nie ma do czego przypisać zdjęcia")))
                .findFirst().orElseThrow(() -> ApiException.notFound("Nie ma takiego artykułu w kartotece"));
        UUID scope = storeCode(code) ? storeId : null;
        UserImages.Stored image = images.store(file, "products", UUID.randomUUID());
        UUID previous = replaceCurrent(code, scope, userId);
        return new ProductPhotoChangeResponse(photos.save(new OwnProductPhoto(code, scope, image, userId)).getId(),
                previous);
    }

    @Transactional
    public ProductPhotoChangeResponse remove(UUID storeId, UUID id, UUID userId) {
        OwnProductPhoto photo = visible(storeId, id);
        if (!photo.isRemoved()) {
            photo.markRemoved(userId);
        }
        return new ProductPhotoChangeResponse(null, id);
    }

    @Transactional
    public ProductPhotoChangeResponse restore(UUID storeId, UUID id, UUID userId) {
        OwnProductPhoto photo = visible(storeId, id);
        if (!photo.isRemoved()) {
            return new ProductPhotoChangeResponse(id, null);
        }
        UUID previous = replaceCurrent(photo.getCode(), photo.getStoreId(), userId);
        photo.restore();
        return new ProductPhotoChangeResponse(id, previous);
    }

    /** Plik zapisany w bazie (bez R2); zdjęcie z R2 ma adres na CDN. */
    @Transactional(readOnly = true)
    public OwnProductPhoto file(UUID id) {
        return photos.findById(id).filter(photo -> photo.getContent() != null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono zdjęcia"));
    }

    /** Kody nadawane w sklepie albo przez wagę (2…) i krótkie: w innym sklepie to inny towar. */
    static boolean storeCode(String code) {
        return code.replaceFirst("^0+", "").length() < 8 || code.startsWith("2") || code.startsWith("02");
    }

    private UUID replaceCurrent(String code, UUID scope, UUID userId) {
        OwnProductPhoto current = photos.findCurrent(code, scope).orElse(null);
        if (current == null) {
            return null;
        }
        current.markRemoved(userId);
        // Najpierw znacznik, potem nowy wpis: jedno obowiązujące zdjęcie pilnuje indeks w bazie.
        photos.saveAllAndFlush(List.of(current));
        return current.getId();
    }

    private OwnProductPhoto visible(UUID storeId, UUID id) {
        return photos.findVisible(id, storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono zdjęcia"));
    }
}
