package com.intermanage.backend.staff.component;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Układ drzewa zespołu: lista węzłów, w której kolejność rodzeństwa to kolejność na liście. Dział może stać w innym
 * dziale, a stanowisko w swoim dziale albo pod innym stanowiskiem tego działu. Lider i zastępca są tylko przy dziale.
 */
public final class TeamTree {

    /** Ilu liderów pokazuje pulpit, gdy żaden dział nie jest oznaczony. */
    public static final int DEFAULT_ON_DASHBOARD = 5;

    public enum Kind {
        DEPARTMENT, POSITION
    }

    /** {@code pinned}: lider działu jest na pulpicie. */
    public record Node(Kind kind, UUID id, UUID parentId, UUID leaderId, UUID deputyId, boolean pinned) {

        public Node under(UUID parent) {
            return new Node(kind, id, parent, leaderId, deputyId, pinned);
        }
    }

    private TeamTree() {
    }

    /**
     * Zapisany układ dopasowany do tego, co jest teraz: usunięte działy i stanowiska znikają, nowe stają na końcu,
     * węzeł bez poprawnego rodzica (albo w pętli) wraca na górę, a osoba, która nie pracuje już w sklepie, przestaje być
     * liderem. {@code departmentIds}: aktywne działy, {@code positionDepartments}: aktywne stanowisko → jego dział.
     */
    public static List<Node> normalize(List<Node> saved, Collection<UUID> departmentIds,
            Map<UUID, UUID> positionDepartments, Set<UUID> employeeIds) {
        Map<UUID, Node> nodes = new LinkedHashMap<>();
        Set<UUID> departments = new HashSet<>(departmentIds);
        for (Node node : saved) {
            boolean department = node.kind() == Kind.DEPARTMENT;
            if (department ? departments.contains(node.id()) : positionDepartments.containsKey(node.id())) {
                UUID leader = department && employeeIds.contains(node.leaderId()) ? node.leaderId() : null;
                UUID deputy = department && employeeIds.contains(node.deputyId())
                        && !node.deputyId().equals(leader) ? node.deputyId() : null;
                nodes.putIfAbsent(node.id(), new Node(node.kind(), node.id(), node.parentId(), leader, deputy,
                        department && node.pinned()));
            }
        }
        departmentIds.forEach(id -> nodes.putIfAbsent(id, new Node(Kind.DEPARTMENT, id, null, null, null, false)));
        positionDepartments.forEach((id, department) -> nodes.putIfAbsent(id,
                new Node(Kind.POSITION, id, department, null, null, false)));

        for (Node node : List.copyOf(nodes.values())) {
            UUID parent = node.parentId();
            if (node.kind() == Kind.DEPARTMENT) {
                if (parent != null && !departments.contains(parent)) {
                    nodes.put(node.id(), node.under(null));
                }
            } else {
                UUID own = positionDepartments.get(node.id());
                if (!own.equals(parent) && (parent == null || !own.equals(positionDepartments.get(parent)))) {
                    nodes.put(node.id(), node.under(own));
                }
            }
        }
        for (Node node : List.copyOf(nodes.values())) {
            if (looped(nodes, node)) {
                nodes.put(node.id(), node.under(positionDepartments.get(node.id())));
            }
        }
        return List.copyOf(nodes.values());
    }

    /** Czy idąc w górę od węzła, wraca się do niego samego. */
    private static boolean looped(Map<UUID, Node> nodes, Node start) {
        Set<UUID> seen = new HashSet<>();
        UUID current = nodes.get(start.id()).parentId();
        while (current != null && seen.add(current)) {
            if (current.equals(start.id())) {
                return true;
            }
            Node next = nodes.get(current);
            current = next == null ? null : next.parentId();
        }
        return false;
    }

    /** Dział z głębokością w drzewie (0 = na górze). */
    public record Placed(Node node, int depth) {
    }

    /** Działy w kolejności czytania drzewa od góry. */
    public static List<Placed> departmentsInOrder(List<Node> nodes) {
        List<Placed> result = new ArrayList<>();
        place(children(nodes), null, 0, Kind.DEPARTMENT, result);
        return result;
    }

    /** Węzeł z całą gałęzią pod nim, rodzic zawsze przed dziećmi; {@code rootId == null} = całe drzewo. */
    public static List<Node> branch(List<Node> nodes, UUID rootId) {
        List<Placed> result = new ArrayList<>();
        if (rootId != null) {
            nodes.stream().filter(node -> node.id().equals(rootId)).forEach(node -> result.add(new Placed(node, 0)));
        }
        place(children(nodes), rootId, 0, null, result);
        return result.stream().map(Placed::node).toList();
    }

    private static Map<UUID, List<Node>> children(List<Node> nodes) {
        Map<UUID, List<Node>> children = new HashMap<>();
        nodes.forEach(node -> children.computeIfAbsent(node.parentId(), id -> new ArrayList<>()).add(node));
        return children;
    }

    private static void place(Map<UUID, List<Node>> children, UUID parent, int depth, Kind only, List<Placed> result) {
        for (Node node : children.getOrDefault(parent, List.of())) {
            if (only == null || node.kind() == only) {
                result.add(new Placed(node, depth));
                place(children, node.id(), depth + 1, only, result);
            }
        }
    }

    /** Działy, których liderzy są na pulpicie: oznaczone, a bez oznaczeń kilka pierwszych z liderem. */
    public static Set<UUID> onDashboard(List<Placed> departments) {
        List<Node> led = departments.stream().map(Placed::node).filter(node -> node.leaderId() != null).toList();
        List<Node> pinned = led.stream().filter(Node::pinned).toList();
        Set<UUID> result = new HashSet<>();
        (pinned.isEmpty() ? led.stream().limit(DEFAULT_ON_DASHBOARD).toList() : pinned)
                .forEach(node -> result.add(node.id()));
        return result;
    }
}
