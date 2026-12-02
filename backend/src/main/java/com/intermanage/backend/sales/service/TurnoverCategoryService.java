package com.intermanage.backend.sales.service;

import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.sales.component.TurnoverCsv;
import com.intermanage.backend.sales.dto.TurnoverCategoryRequest;
import com.intermanage.backend.sales.dto.TurnoverCategoryResponse;
import com.intermanage.backend.sales.entity.TurnoverCategory;
import com.intermanage.backend.sales.mapper.TurnoverCategoryMapper;
import com.intermanage.backend.sales.repository.TurnoverCategoryRepository;

/**
 * Kategorie pliku obrotów z dostawcami (Ustawienia, tylko właściciel): nazwa kolumny z szablonu i kody nomenklatury.
 * Kod nomenklatury należy najwyżej do jednej kategorii; bardziej szczegółowy kod innej kategorii (rodzina w rejonie)
 * jest dozwolony i wygrywa. Usunięcie to znacznik z przywróceniem.
 */
@Service
public class TurnoverCategoryService {

    private final TurnoverCategoryRepository categories;
    private final AppUserRepository users;
    private final TurnoverCategoryMapper mapper;

    public TurnoverCategoryService(TurnoverCategoryRepository categories, AppUserRepository users,
            TurnoverCategoryMapper mapper) {
        this.categories = categories;
        this.users = users;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<TurnoverCategoryResponse> list() {
        return categories.findActive().stream().map(mapper::toResponse).toList();
    }

    @Transactional
    public TurnoverCategoryResponse create(TurnoverCategoryRequest request, UUID userId) {
        String name = name(request.name());
        requireFreeName(name, null);
        List<String> codes = codes(request.nomenclatureCodes());
        requireFreeCodes(codes, null);
        return mapper.toResponse(categories.saveAndFlush(new TurnoverCategory(name, codes, user(userId))));
    }

    @Transactional
    public TurnoverCategoryResponse update(UUID id, TurnoverCategoryRequest request, UUID userId) {
        TurnoverCategory category = categories.findById(id).filter(found -> found.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono kategorii"));
        String name = name(request.name());
        requireFreeName(name, id);
        List<String> codes = codes(request.nomenclatureCodes());
        requireFreeCodes(codes, id);
        category.update(name, codes, user(userId));
        categories.flush();
        return mapper.toResponse(category);
    }

    @Transactional
    public void delete(UUID id, UUID userId) {
        TurnoverCategory category = found(id);
        if (category.getDeletedAt() == null) {
            category.markDeleted(user(userId));
            categories.flush();
        }
    }

    @Transactional
    public TurnoverCategoryResponse restore(UUID id) {
        TurnoverCategory category = found(id);
        if (category.getDeletedAt() != null) {
            requireFreeName(category.getName(), id);
            requireFreeCodes(category.getNomenclatureCodes(), id);
            category.restore();
            categories.flush();
        }
        return mapper.toResponse(category);
    }

    /** Dopisuje kolumny kategorii z szablonu, których jeszcze nie ma (bez nomenklatury); zwraca dopisane. */
    @Transactional
    public List<TurnoverCategoryResponse> addFromTemplate(MultipartFile file, UUID userId) {
        TurnoverCsv csv = TurnoverCsv.parse(bytes(file));
        Set<String> known = new HashSet<>(categories.findActive().stream().map(c -> key(c.getName())).toList());
        List<TurnoverCategory> added = csv.categoryColumns().values().stream()
                .filter(name -> known.add(key(name)))
                .map(name -> new TurnoverCategory(name(name), List.of(), user(userId)))
                .toList();
        return categories.saveAllAndFlush(added).stream().map(mapper::toResponse).toList();
    }

    /** Klucz porównania nazwy kolumny z kategorią: bez wielkości liter i powtórzonych spacji. */
    static String key(String name) {
        return name.strip().replaceAll("\\s+", " ").toLowerCase(Locale.ROOT);
    }

    static byte[] bytes(MultipartFile file) {
        if (file == null || file.isEmpty()) {
            throw ApiException.badRequest("Wybierz plik CSV");
        }
        try {
            return file.getBytes();
        } catch (IOException e) {
            throw ApiException.badRequest("Nie udało się odczytać pliku");
        }
    }

    private TurnoverCategory found(UUID id) {
        return categories.findById(id).orElseThrow(() -> ApiException.notFound("Nie znaleziono kategorii"));
    }

    private static String name(String name) {
        return name.strip().replaceAll("\\s+", " ");
    }

    private void requireFreeName(String name, UUID exceptId) {
        if (categories.existsActiveName(name, exceptId)) {
            throw ApiException.conflict("Kategoria „" + name + "” już istnieje");
        }
    }

    private void requireFreeCodes(List<String> codes, UUID exceptId) {
        for (TurnoverCategory other : categories.findActive()) {
            if (other.getId().equals(exceptId)) {
                continue;
            }
            for (String code : codes) {
                if (other.getNomenclatureCodes().contains(code)) {
                    throw ApiException.conflict(
                            "Nomenklatura " + code + " jest już w kategorii „" + other.getName() + "”");
                }
            }
        }
    }

    private static List<String> codes(List<String> codes) {
        return codes.stream().distinct().sorted().toList();
    }

    private AppUser user(UUID userId) {
        return userId != null ? users.getReferenceById(userId) : null;
    }
}
