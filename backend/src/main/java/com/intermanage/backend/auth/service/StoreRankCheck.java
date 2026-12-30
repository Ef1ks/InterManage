package com.intermanage.backend.auth.service;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.component.StoreRoleDefaults;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.entity.StoreRole;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.repository.StoreRoleRepository;

/**
 * Czy osoba ma w sklepie rangę co najmniej kierownika: właściciel, Aderon albo ranga w hierarchii sklepu na miejscu
 * Kierownika lub wyżej (Dyrektor). Kolejność rang sklep ustawia sam, więc liczy się miejsce rangi Kierownik w tym
 * sklepie; rangi poza hierarchią (Księgowość, Kadry) się nie liczą.
 */
@Service
public class StoreRankCheck {

    private final AppUserRepository users;
    private final StoreRoleRepository ranks;

    public StoreRankCheck(AppUserRepository users, StoreRoleRepository ranks) {
        this.users = users;
        this.ranks = ranks;
    }

    /**
     * Jak {@link #managerOrAbove}, ale też Zastępca kierownika, bo prowadzi sklep pod nieobecność kierownika: liderzy
     * działów i Aktualnie w pracy z numerami telefonów.
     */
    @Transactional(readOnly = true)
    public boolean seesTeam(UUID userId, UUID storeId) {
        AppUser user = users.findById(userId).orElse(null);
        return user != null && !teamStores(user, List.of(storeId)).isEmpty();
    }

    /** Sklepy z listy, w których konto widzi liderów i Aktualnie w pracy. */
    @Transactional(readOnly = true)
    public List<UUID> teamStores(AppUser user, List<UUID> storeIds) {
        if (user.isOwner() || storeIds.isEmpty()) {
            return storeIds;
        }
        Map<UUID, Integer> managers = new HashMap<>();
        ranks.findActiveByKeyInStores(StoreRoleDefaults.MANAGER, storeIds)
                .forEach(manager -> managers.put(manager.getStore().getId(), manager.getPosition()));
        return storeIds.stream().filter(storeId -> {
            StoreRole rank = user.rankIn(storeId);
            if (rank == null || rank.isOutsideHierarchy()) {
                return false;
            }
            Integer manager = managers.get(storeId);
            return rank.isAdmin() || StoreRoleDefaults.DEPUTY_MANAGER.equals(rank.getKey())
                    || manager != null && rank.getPosition() <= manager;
        }).toList();
    }

    @Transactional(readOnly = true)
    public boolean managerOrAbove(UUID userId, UUID storeId) {
        AppUser user = users.findById(userId).orElse(null);
        if (user == null) {
            return false;
        }
        if (user.isOwner()) {
            return true;
        }
        StoreRole rank = user.rankIn(storeId);
        if (rank == null) {
            return false;
        }
        if (rank.isAdmin()) {
            return true;
        }
        if (rank.isOutsideHierarchy()) {
            return false;
        }
        return ranks.findActiveByKey(storeId, StoreRoleDefaults.MANAGER)
                .map(manager -> rank.getPosition() <= manager.getPosition())
                .orElse(false);
    }
}
