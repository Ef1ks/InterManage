package com.intermanage.backend.auth.service;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.dto.StoreUserResponse;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.mapper.UserMapper;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.staff.entity.StaffEmployee;
import com.intermanage.backend.staff.repository.StaffEmployeeRepository;

/**
 * Użytkownicy sklepu: każde konto z dostępem do sklepu (przypisany sklep albo właściciel aplikacji), z rangą w tym
 * sklepie i stanowiskiem z Pracowników. Konta zakłada się w Pracownikach albo z tej listy (zawsze ze stanowiskiem),
 * a właściciel zakłada Aderonów w panelu administratora.
 */
@Service
public class StoreUserService {

    private final AppUserRepository users;
    private final StaffEmployeeRepository employees;
    private final UserMapper mapper;
    private final StoreRoleService ranks;

    public StoreUserService(AppUserRepository users, StaffEmployeeRepository employees, UserMapper mapper,
            StoreRoleService ranks) {
        this.users = users;
        this.employees = employees;
        this.mapper = mapper;
        this.ranks = ranks;
    }

    /** {@code viewerId}: kto ogląda listę; {@code manageable} mówi, komu może zmienić stanowisko (rangę). */
    @Transactional(readOnly = true)
    public List<StoreUserResponse> list(UUID storeId, UUID viewerId) {
        StoreRoleService.Actor viewer = ranks.actor(viewerId, storeId);
        List<AppUser> withAccess = users.findAllWithRole().stream()
                .filter(user -> user.getDeletedAt() == null)
                .filter(user -> user.isOwner()
                        || user.getStores().stream().anyMatch(store -> store.getId().equals(storeId)))
                .toList();
        Map<UUID, StaffEmployee> positions = employees.findActiveOfUsers(
                        withAccess.stream().map(AppUser::getId).toList()).stream()
                .collect(Collectors.toMap(employee -> employee.getUser().getId(), Function.identity(), (a, b) -> a));
        return withAccess.stream()
                .map(user -> mapper.toStoreUser(user, storeId, positions.get(user.getId()),
                        ranks.canManage(viewer, storeId, user)))
                .toList();
    }
}
