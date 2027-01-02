package com.intermanage.backend.auth.service;

import java.util.Comparator;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.dto.PermissionCategoryResponse;
import com.intermanage.backend.auth.dto.PermissionModulesResponse;
import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionLevel;
import com.intermanage.backend.auth.entity.PermissionModuleReview;
import com.intermanage.backend.auth.entity.StoreRole;
import com.intermanage.backend.auth.mapper.PermissionCategoryMapper;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.repository.PermissionModuleReviewRepository;
import com.intermanage.backend.auth.repository.StoreRoleRepository;
import com.intermanage.backend.common.exception.ApiException;

/**
 * Lista modułów do tabeli uprawnień i nowe moduły. Moduł dodany w nowej wersji aplikacji ma od razu tylko właściciel
 * i Aderon; właściciel decyduje raz dla wszystkich sklepów, które rangi go dostaną, albo że zostaje dla Aderona.
 */
@Service
public class PermissionModuleService {

    private final PermissionModuleReviewRepository reviews;
    private final StoreRoleRepository ranks;
    private final AppUserRepository users;
    private final PermissionCategoryMapper mapper;

    public PermissionModuleService(PermissionModuleReviewRepository reviews, StoreRoleRepository ranks,
            AppUserRepository users, PermissionCategoryMapper mapper) {
        this.reviews = reviews;
        this.ranks = ranks;
        this.users = users;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<PermissionCategoryResponse> modules() {
        Set<PermissionCategory> decided = decided();
        return PermissionCategory.modules().stream()
                .map(module -> mapper.toResponse(module, !decided.contains(module))).toList();
    }

    @Transactional(readOnly = true)
    public PermissionModulesResponse pending() {
        List<PermissionCategoryResponse> pending = modules().stream().filter(PermissionCategoryResponse::pending)
                .toList();
        return new PermissionModulesResponse(pending, pending.isEmpty() ? List.of() : rankKeys());
    }

    @Transactional
    public PermissionModulesResponse review(PermissionCategory module, Map<String, PermissionLevel> levels,
            UUID ownerId) {
        if (!module.assignable()) {
            throw ApiException.badRequest("Tego uprawnienia nie nadaje się rangom");
        }
        if (reviews.existsById(module)) {
            throw ApiException.conflict("Uprawnienia modułu „" + module.label() + "” są już ustawione. Zmienisz je "
                    + "w Hierarchii sklepu.");
        }
        for (StoreRole rank : ranks.findAllActive()) {
            PermissionLevel level = levels.get(rank.getKey());
            if (level == null || rank.isAdmin()) {
                continue;
            }
            Map<PermissionCategory, PermissionLevel> permissions = new EnumMap<>(PermissionCategory.class);
            permissions.putAll(rank.getPermissions());
            permissions.put(module, level);
            rank.replacePermissions(permissions);
        }
        reviews.save(new PermissionModuleReview(module, levels.isEmpty(), users.getReferenceById(ownerId)));
        reviews.flush();
        return pending();
    }

    /** Moduły, których nowy sklep nie daje domyślnym rangom: jeszcze nieustawione albo tylko dla Aderona. */
    @Transactional(readOnly = true)
    public Set<PermissionCategory> withheld() {
        List<PermissionModuleReview> all = reviews.findAll();
        Set<PermissionCategory> open = all.stream().filter(review -> !review.isAdminOnly())
                .map(PermissionModuleReview::getId).collect(Collectors.toSet());
        return PermissionCategory.modules().stream().filter(module -> !open.contains(module))
                .collect(Collectors.toSet());
    }

    private Set<PermissionCategory> decided() {
        return reviews.findAll().stream().map(PermissionModuleReview::getId).collect(Collectors.toSet());
    }

    /** Rangi wszystkich sklepów po kluczu: nazwa z pierwszego sklepu, kolejność jak w hierarchii. */
    private List<PermissionModulesResponse.Rank> rankKeys() {
        Map<String, List<StoreRole>> byKey = ranks.findAllActive().stream().filter(rank -> !rank.isAdmin())
                .sorted(Comparator.comparing(StoreRole::isOutsideHierarchy).thenComparingInt(StoreRole::getPosition))
                .collect(Collectors.groupingBy(StoreRole::getKey, LinkedHashMap::new, Collectors.toList()));
        return byKey.entrySet().stream().map(entry -> new PermissionModulesResponse.Rank(entry.getKey(),
                entry.getValue().get(0).getName(), entry.getValue().size())).toList();
    }
}
