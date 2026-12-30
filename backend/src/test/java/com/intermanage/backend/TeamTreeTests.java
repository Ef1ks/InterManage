package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.staff.component.TeamTree;
import com.intermanage.backend.staff.component.TeamTree.Kind;
import com.intermanage.backend.staff.component.TeamTree.Node;

class TeamTreeTests {

    private final UUID management = UUID.randomUUID();
    private final UUID tills = UUID.randomUUID();
    private final UUID deli = UUID.randomUUID();
    private final UUID cashier = UUID.randomUUID();
    private final UUID headCashier = UUID.randomUUID();
    private final UUID cook = UUID.randomUUID();
    private final UUID anna = UUID.randomUUID();
    private final List<UUID> departments = List.of(management, tills, deli);

    @Test
    void unsavedTreeHasEveryDepartmentOnTopWithItsPositions() {
        List<Node> nodes = normalize(List.of());
        assertThat(TeamTree.departmentsInOrder(nodes)).extracting(item -> item.node().id())
                .containsExactly(management, tills, deli);
        assertThat(parent(nodes, cashier)).isEqualTo(tills);
        assertThat(parent(nodes, cook)).isEqualTo(deli);
    }

    @Test
    void savedLayoutSurvivesAndNewOrMissingThingsAreFixed() {
        List<Node> nodes = normalize(List.of(
                department(tills, management, anna), department(management, null, null),
                position(headCashier, tills), position(cashier, headCashier),
                // Stanowisko pod cudzym działem wraca do swojego, a usunięty dział znika.
                position(cook, tills), department(UUID.randomUUID(), null, null),
                new Node(Kind.DEPARTMENT, deli, UUID.randomUUID(), UUID.randomUUID(), null, true)));
        assertThat(nodes).hasSize(6);
        assertThat(parent(nodes, tills)).isEqualTo(management);
        assertThat(parent(nodes, cashier)).isEqualTo(headCashier);
        assertThat(parent(nodes, cook)).isEqualTo(deli);
        assertThat(parent(nodes, deli)).isNull();
        // Osoba spoza sklepu przestaje być liderem.
        assertThat(find(nodes, deli).leaderId()).isNull();
        assertThat(find(nodes, tills).leaderId()).isEqualTo(anna);
        assertThat(TeamTree.departmentsInOrder(nodes)).extracting(TeamTree.Placed::depth).containsExactly(0, 1, 0);
    }

    @Test
    void loopsGoBackToTheTop() {
        List<Node> nodes = normalize(List.of(department(tills, deli, null), department(deli, tills, null),
                department(management, management, null), position(cashier, headCashier),
                position(headCashier, cashier)));
        assertThat(TeamTree.departmentsInOrder(nodes)).hasSize(3);
        assertThat(TeamTree.branch(nodes, null)).hasSize(6);
    }

    @Test
    void dashboardShowsPinnedLeadersOrTheFirstOnes() {
        List<Node> led = normalize(List.of(department(management, null, anna), department(tills, null, anna)));
        assertThat(TeamTree.onDashboard(TeamTree.departmentsInOrder(led)))
                .containsExactlyInAnyOrder(management, tills);
        List<Node> pinned = normalize(List.of(department(management, null, anna),
                new Node(Kind.DEPARTMENT, tills, null, anna, null, true),
                new Node(Kind.DEPARTMENT, deli, null, null, null, true)));
        assertThat(TeamTree.onDashboard(TeamTree.departmentsInOrder(pinned))).containsExactly(tills);
    }

    private List<Node> normalize(List<Node> saved) {
        Map<UUID, UUID> positions = new LinkedHashMap<>();
        positions.put(cashier, tills);
        positions.put(headCashier, tills);
        positions.put(cook, deli);
        return TeamTree.normalize(saved, departments, positions, new HashSet<>(Set.of(anna)));
    }

    private static Node department(UUID id, UUID parent, UUID leader) {
        return new Node(Kind.DEPARTMENT, id, parent, leader, null, false);
    }

    private static Node position(UUID id, UUID parent) {
        return new Node(Kind.POSITION, id, parent, null, null, false);
    }

    private static Node find(List<Node> nodes, UUID id) {
        return nodes.stream().filter(node -> node.id().equals(id)).findFirst().orElseThrow();
    }

    private static UUID parent(List<Node> nodes, UUID id) {
        return find(nodes, id).parentId();
    }
}
