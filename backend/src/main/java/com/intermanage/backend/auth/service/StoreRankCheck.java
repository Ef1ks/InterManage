package com.intermanage.backend.auth.service;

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
