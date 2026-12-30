package com.intermanage.backend.staff.service;

import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.component.UserImages;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.UserAvatarRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.chat.repository.ChatProfileRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.staff.component.TeamTree;
import com.intermanage.backend.staff.dto.TeamNowResponse;
import com.intermanage.backend.staff.dto.TeamNowResponse.Person;
import com.intermanage.backend.staff.dto.TeamNowResponse.State;
import com.intermanage.backend.staff.entity.StaffEmployee;

/**
 * Aktualnie w pracy: zespół sklepu działami z drzewa, z liderami, stanem każdej osoby i telefonem. Nieobecny jest po
 * prostu nieobecny, bez powodu z Kadr.
 */
@Service
public class TeamNowService {

    private final StaffTreeService tree;
    private final StaffTimeService time;
    private final ChatProfileRepository profiles;
    private final UserAvatarRepository avatars;
    private final UserImages images;

    public TeamNowService(StaffTreeService tree, StaffTimeService time, ChatProfileRepository profiles,
            UserAvatarRepository avatars, UserImages images) {
        this.tree = tree;
        this.time = time;
        this.profiles = profiles;
        this.avatars = avatars;
        this.images = images;
    }

    @Transactional(readOnly = true)
    public TeamNowResponse now(UUID storeId, AppUserPrincipal principal) {
        boolean hours = principal.administers() || principal.has("STAFF_TIME:VIEW");
        StaffTreeService.Current current = tree.current(storeId);
        Map<UUID, StaffTimeService.TeamDuty> duty = new HashMap<>();
        time.teamOnDuty(storeId).forEach(person -> duty.put(person.employee().getId(), person));

        // Pracownicy sklepu i osoby z innych sklepów firmy, które mają tu teraz zmianę albo odbitą kartę.
        Map<UUID, StaffEmployee> team = new LinkedHashMap<>();
        current.employees().forEach(employee -> team.put(employee.getId(), employee));
        duty.values().forEach(person -> team.putIfAbsent(person.employee().getId(), person.employee()));

        List<UUID> userIds = team.values().stream().filter(StaffEmployee::hasAccount)
                .map(employee -> employee.getUser().getId()).toList();
        Map<UUID, String> phones = new HashMap<>();
        Map<UUID, String> photos = new HashMap<>();
        if (!userIds.isEmpty()) {
            profiles.findAllById(userIds).forEach(profile -> phones.put(profile.getUserId(), profile.getPhone()));
            avatars.findSummaries(userIds).forEach(avatar -> photos.put(avatar.getUserId(),
                    images.url(avatar.getStorageKey(), "/api/auth/avatar/" + avatar.getId())));
        }

        Map<UUID, Person> people = new HashMap<>();
        Map<UUID, List<Person>> byDepartment = new HashMap<>();
        team.forEach((id, employee) -> {
            StaffTimeService.TeamDuty shift = duty.get(id);
            AppUser user = employee.getUser();
            UUID userId = user == null ? null : user.getId();
            Person person = new Person(id, user != null && user.isEnabled() ? userId : null,
                    employee.getDisplayName(), photos.get(userId), employee.getPosition().getName(),
                    employee.getPhone() != null ? employee.getPhone() : phones.get(userId),
                    shift == null ? State.ABSENT : shift.since() != null ? State.PRESENT : State.EXPECTED,
                    hours && shift != null ? shift.start() : null, hours && shift != null ? shift.end() : null,
                    hours && shift != null ? shift.since() : null,
                    employee.getStore().getId().equals(storeId) ? null : employee.getStore().getNumber());
            people.put(id, person);
            byDepartment.computeIfAbsent(employee.getPosition().getDepartment().getId(), key -> new ArrayList<>())
                    .add(person);
        });
        Comparator<Person> order = Comparator.comparing(Person::state)
                .thenComparing(person -> person.name().toLowerCase());
        byDepartment.values().forEach(list -> list.sort(order));

        List<TeamTree.Placed> placed = TeamTree.departmentsInOrder(current.nodes());
        Set<UUID> onDashboard = TeamTree.onDashboard(placed);
        List<TeamNowResponse.Department> departments = placed.stream().map(item -> {
            TeamTree.Node node = item.node();
            return new TeamNowResponse.Department(node.id(), current.departments().get(node.id()).getName(),
                    item.depth(), onDashboard.contains(node.id()), person(people, node.leaderId()),
                    person(people, node.deputyId()), byDepartment.getOrDefault(node.id(), List.of()));
        }).toList();
        return new TeamNowResponse(LocalDateTime.now(StoreTime.ZONE), hours, principal.has("STAFF:EDIT"),
                principal.has("STAFF:VIEW") ? tree.pendingOffers(storeId) : 0, departments);
    }

    private static Person person(Map<UUID, Person> people, UUID id) {
        return id == null ? null : people.get(id);
    }
}
