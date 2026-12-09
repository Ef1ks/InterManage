package com.intermanage.backend.sales.service;

import java.time.YearMonth;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.sales.dto.TurnoverRuleRequest;
import com.intermanage.backend.sales.dto.TurnoverRuleResponse;
import com.intermanage.backend.sales.entity.TurnoverCategory;
import com.intermanage.backend.sales.entity.TurnoverRule;
import com.intermanage.backend.sales.entity.TurnoverRuleSource;
import com.intermanage.backend.sales.mapper.TurnoverCategoryMapper;
import com.intermanage.backend.sales.repository.TurnoverCategoryRepository;
import com.intermanage.backend.sales.repository.TurnoverRuleRepository;

/**
 * Odpowiedzi pliku obrotów (dostawca + kod nomenklatury → kolumna albo „nie liczyć”): zapis z okna uzupełniania,
 * lista w Ustawieniach, usuwanie znacznikiem i przywracanie. Nowa odpowiedź dla tej samej pary zastępuje starą.
 */
@Service
public class TurnoverRuleService {

    private final TurnoverRuleRepository rules;
    private final TurnoverCategoryRepository categories;
    private final AppUserRepository users;
    private final TurnoverCategoryMapper mapper;

    public TurnoverRuleService(TurnoverRuleRepository rules, TurnoverCategoryRepository categories,
            AppUserRepository users, TurnoverCategoryMapper mapper) {
        this.rules = rules;
        this.categories = categories;
        this.users = users;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<TurnoverRuleResponse> list() {
        return rules.findActive().stream().map(mapper::toResponse).toList();
    }

    @Transactional
    public List<TurnoverRuleResponse> save(List<TurnoverRuleRequest> answers, YearMonth month, UUID userId) {
        Map<UUID, TurnoverCategory> active = new HashMap<>();
        categories.findActive().forEach(category -> active.put(category.getId(), category));
        List<TurnoverRule> created = new ArrayList<>();
        AppUser user = user(userId);
        for (TurnoverRuleRequest answer : answers) {
            TurnoverCategory category = null;
            if (answer.categoryId() != null) {
                category = active.get(answer.categoryId());
                if (category == null) {
                    throw ApiException.badRequest("Nie ma już kolumny wybranej dla " + answer.supplierName());
                }
            }
            created.add(new TurnoverRule(answer.nip(), answer.supplierName().strip(), answer.code(), category,
                    TurnoverRuleSource.ANSWER, month == null ? null : month.atDay(1), user));
        }
        replace(created, user);
        return created.stream().map(mapper::toResponse).toList();
    }

    /** Zapisuje odpowiedzi, a wcześniejsze dla tych samych par (NIP + kod) dostają znacznik usunięcia. */
    void replace(List<TurnoverRule> created, AppUser user) {
        List<String> keys = created.stream().map(rule -> rule.getNip() + "|" + rule.getCode()).toList();
        rules.findActiveByNips(created.stream().map(TurnoverRule::getNip).distinct().toList()).stream()
                .filter(old -> keys.contains(old.getNip() + "|" + old.getCode()))
                .forEach(old -> old.markDeleted(user));
        // Unikalny indeks aktywnych par: znaczniki muszą trafić do bazy przed nowymi wierszami.
        rules.flush();
        rules.saveAll(created);
        rules.flush();
    }

    @Transactional
    public void delete(UUID id, UUID userId) {
        TurnoverRule rule = found(id);
        if (rule.getDeletedAt() == null) {
            rule.markDeleted(user(userId));
            rules.flush();
        }
    }

    @Transactional
    public TurnoverRuleResponse restore(UUID id) {
        TurnoverRule rule = found(id);
        if (rule.getDeletedAt() != null) {
            boolean taken = rules.findActiveByNips(List.of(rule.getNip())).stream()
                    .anyMatch(other -> other.getCode().equals(rule.getCode()));
            if (taken) {
                throw ApiException.conflict("Ten dostawca ma już nowszą odpowiedź dla tej nomenklatury");
            }
            rule.restore();
            rules.flush();
        }
        return mapper.toResponse(rule);
    }

    /** NIP -> kod -> odpowiedź (bez usuniętych). */
    @Transactional(readOnly = true)
    public Map<String, Map<String, TurnoverRule>> byNip() {
        Map<String, Map<String, TurnoverRule>> byNip = new HashMap<>();
        rules.findActive().forEach(
                rule -> byNip.computeIfAbsent(rule.getNip(), nip -> new HashMap<>()).put(rule.getCode(), rule));
        return byNip;
    }

    AppUser user(UUID userId) {
        return userId != null ? users.getReferenceById(userId) : null;
    }

    private TurnoverRule found(UUID id) {
        return rules.findById(id).orElseThrow(() -> ApiException.notFound("Nie znaleziono odpowiedzi"));
    }
}
