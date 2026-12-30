package com.intermanage.backend.staff.service;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.entity.StoreRole;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.auth.service.StoreRankCheck;
import com.intermanage.backend.auth.service.StoreRoleService;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.staff.component.TeamTree;
import com.intermanage.backend.staff.component.TeamTree.Kind;
import com.intermanage.backend.staff.component.TeamTree.Node;
import com.intermanage.backend.staff.dto.StaffTreeOfferRequest;
import com.intermanage.backend.staff.dto.StaffTreeRequest;
import com.intermanage.backend.staff.dto.StaffTreeResponse;
import com.intermanage.backend.staff.entity.StaffDepartment;
import com.intermanage.backend.staff.entity.StaffEmployee;
import com.intermanage.backend.staff.entity.StaffPosition;
import com.intermanage.backend.staff.entity.StaffTree;
import com.intermanage.backend.staff.entity.StaffTreeOffer;
import com.intermanage.backend.staff.repository.StaffDepartmentRepository;
import com.intermanage.backend.staff.repository.StaffEmployeeRepository;
import com.intermanage.backend.staff.repository.StaffPositionRepository;
import com.intermanage.backend.staff.repository.StaffTreeOfferRepository;
import com.intermanage.backend.staff.repository.StaffTreeRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StorePartnerRepository;
import com.intermanage.backend.store.repository.StoreRepository;

import tools.jackson.databind.json.JsonMapper;

/**
 * Drzewo zespołu sklepu: kto nad kim jest, liderzy działów i przesyłanie schematu sklepom zaprzyjaźnionym. Działy i
 * stanowiska są wspólne dla firmy ({@link StaffStructureService}), układ i liderzy osobni w każdym sklepie. Drzewo
 * tylko pokazuje strukturę: uprawnienia, zlecanie zadań i grafik zależą od hierarchii rang.
 */
@Service
public class StaffTreeService {

    private final StaffTreeRepository trees;
    private final StaffTreeOfferRepository offers;
    private final StaffDepartmentRepository departments;
    private final StaffPositionRepository positions;
    private final StaffEmployeeRepository employees;
    private final StoreRepository stores;
    private final StorePartnerRepository partners;
    private final AppUserRepository users;
    private final StoreRoleService storeRoles;
    private final StoreRankCheck ranks;
    private final JsonMapper json;

    public StaffTreeService(StaffTreeRepository trees, StaffTreeOfferRepository offers,
            StaffDepartmentRepository departments, StaffPositionRepository positions,
            StaffEmployeeRepository employees, StoreRepository stores, StorePartnerRepository partners,
            AppUserRepository users, StoreRoleService storeRoles, StoreRankCheck ranks, JsonMapper json) {
        this.trees = trees;
        this.offers = offers;
        this.departments = departments;
        this.positions = positions;
        this.employees = employees;
        this.stores = stores;
        this.partners = partners;
        this.users = users;
        this.storeRoles = storeRoles;
        this.ranks = ranks;
        this.json = json;
    }

    /** Obowiązujący układ z tym, co jest teraz w firmie i w sklepie. */
    public record Current(UUID versionId, List<Node> nodes, Map<UUID, StaffDepartment> departments,
            Map<UUID, StaffPosition> positions, List<StaffEmployee> employees) {
    }

    /** Pracownicy są w kolejności nazwisk, bez zakończonych. */
    @Transactional(readOnly = true)
    public Current current(UUID storeId) {
        String company = store(storeId).companyKey();
        Map<UUID, StaffDepartment> departmentsById = new LinkedHashMap<>();
        departments.findActive(company).forEach(department -> departmentsById.put(department.getId(), department));
        Map<UUID, StaffPosition> positionsById = new LinkedHashMap<>();
        positions.findActive(company).forEach(position -> positionsById.put(position.getId(), position));
        List<StaffEmployee> people = employees.findInStores(List.of(storeId)).stream()
                .filter(employee -> employee.getEndedAt() == null).toList();
        StaffTree saved = trees.findCurrent(storeId).orElse(null);
        List<Node> nodes = normalize(saved == null ? List.of() : read(saved.getPayload()), departmentsById,
                positionsById, people);
        return new Current(saved == null ? null : saved.getId(), nodes, departmentsById, positionsById, people);
    }

    @Transactional(readOnly = true)
    public StaffTreeResponse tree(UUID storeId, AppUserPrincipal principal) {
        return response(storeId, principal, List.of());
    }

    @Transactional
    public StaffTreeResponse save(UUID storeId, StaffTreeRequest request, AppUserPrincipal principal) {
        Current current = current(storeId);
        if (!Objects.equals(current.versionId(), request.versionId())) {
            throw ApiException.conflict("Ktoś zmienił drzewo w międzyczasie. Pokazuję nowe, powtórz swoją zmianę.");
        }
        List<Node> wanted = request.nodes().stream().map(node -> new Node(node.kind(), node.id(), node.parentId(),
                node.leaderId(), node.deputyId(), node.pinned())).toList();
        Set<UUID> people = current.employees().stream().map(StaffEmployee::getId).collect(Collectors.toSet());
        Map<UUID, Node> normalized = new HashMap<>();
        List<Node> nodes = normalize(wanted, current.departments(), current.positions(), current.employees());
        nodes.forEach(node -> normalized.put(node.id(), node));
        for (Node node : wanted) {
            if (node.leaderId() != null && !people.contains(node.leaderId())
                    || node.deputyId() != null && !people.contains(node.deputyId())) {
                throw ApiException.badRequest("Liderem może być tylko osoba, która pracuje w tym sklepie");
            }
            if (node.leaderId() != null && node.leaderId().equals(node.deputyId())) {
                throw ApiException.badRequest("Lider i zastępca to muszą być dwie różne osoby");
            }
            Node kept = normalized.get(node.id());
            // Dział albo stanowisko usunięte w międzyczasie po prostu znika, reszta musi zostać tam, gdzie ją upuszczono.
            if (kept != null && !Objects.equals(kept.parentId(), node.parentId())) {
                throw ApiException.badRequest(node.kind() == Kind.POSITION
                        ? "Stanowisko może stać tylko w swoim dziale. Do innego działu przenosi się je w „Działy i stanowiska”."
                        : "Dział nie może stać pod samym sobą");
            }
        }
        if (!nodes.equals(current.nodes())) {
            store(storeId, nodes, principal.getId());
        }
        return response(storeId, principal, List.of());
    }

    // ---------- przesyłanie schematu ----------

    /** Węzeł schematu: nazwa zamiast id, {@code parent} = indeks węzła wyżej na liście ({@code null} = na górze). */
    public record SchemaNode(Kind kind, String name, Integer parent, String roleKey) {
    }

    /** Układ odbiorcy sprzed przyjęcia i działy oraz stanowiska, które przyjęcie dopisało. */
    public record Undo(List<Node> nodes, List<UUID> departments, List<UUID> positions) {
    }

    @Transactional
    public StaffTreeResponse offer(UUID storeId, StaffTreeOfferRequest request, AppUserPrincipal principal) {
        Current current = current(storeId);
        if (request.departmentId() != null && !current.departments().containsKey(request.departmentId())) {
            throw ApiException.notFound("Nie znaleziono działu");
        }
        List<SchemaNode> schema = schema(current, request.departmentId());
        if (schema.isEmpty()) {
            throw ApiException.badRequest("Drzewo jest puste. Najpierw dodaj działy.");
        }
        AppUser actor = users.getReferenceById(principal.getId());
        String payload = json.writeValueAsString(schema);
        Store from = store(storeId);
        for (UUID targetId : new LinkedHashSet<>(request.storeIds())) {
            if (targetId.equals(storeId) || !partners.arePartners(storeId, targetId)) {
                throw ApiException.badRequest("Schemat przesyła się tylko sklepom zaprzyjaźnionym");
            }
            offers.findPending(storeId, targetId).ifPresent(previous -> previous.cancel(actor));
            offers.flush();
            offers.save(new StaffTreeOffer(from, store(targetId), payload, actor));
        }
        offers.flush();
        return response(storeId, principal, List.of());
    }

    /**
     * Działy i stanowiska o tych samych nazwach łączą się z istniejącymi (zostają przy nich liderzy i ranga), brakujące
     * są dopisywane, a reszta drzewa odbiorcy zostaje. Całe drzewo staje na górze, gałąź tam, gdzie był jej dział.
     */
    @Transactional
    public StaffTreeResponse accept(UUID storeId, UUID offerId, AppUserPrincipal principal) {
        requireAccept(storeId, principal);
        StaffTreeOffer offer = pending(offerId);
        if (!offer.getToStore().getId().equals(storeId)) {
            throw ApiException.forbidden("Schemat przyjmuje sklep, któremu go przesłano");
        }
        AppUser actor = users.getReferenceById(principal.getId());
        Current before = current(storeId);
        List<SchemaNode> schema = Arrays.asList(json.readValue(offer.getPayload(), SchemaNode[].class));
        List<UUID> createdDepartments = new ArrayList<>();
        List<UUID> createdPositions = new ArrayList<>();
        List<String> lowered = new ArrayList<>();
        Map<UUID, Node> existing = new LinkedHashMap<>();
        before.nodes().forEach(node -> existing.put(node.id(), node));

        String company = store(storeId).companyKey();
        // Rodzic jest zawsze wcześniej na liście, więc dział stanowiska jest już znany.
        UUID[] ids = new UUID[schema.size()];
        StaffDepartment[] owners = new StaffDepartment[schema.size()];
        // Jedna gałąź zostaje tam, gdzie odbiorca ma jej dział.
        boolean branch = schema.stream().filter(node -> node.parent() == null).count() == 1;
        List<Node> placed = new ArrayList<>();
        for (int index = 0; index < schema.size(); index++) {
            SchemaNode node = schema.get(index);
            UUID parentId = node.parent() == null ? null : ids[node.parent()];
            if (node.kind() == Kind.DEPARTMENT) {
                StaffDepartment department = before.departments().values().stream()
                        .filter(found -> found.getName().equalsIgnoreCase(node.name())).findFirst().orElse(null);
                if (department == null) {
                    department = departments.saveAndFlush(new StaffDepartment(company, node.name(), actor));
                    createdDepartments.add(department.getId());
                }
                ids[index] = department.getId();
                owners[index] = department;
            } else {
                StaffDepartment department = owners[node.parent()];
                StaffPosition position = before.positions().values().stream()
                        .filter(found -> found.getDepartment().getId().equals(department.getId())
                                && found.getName().equalsIgnoreCase(node.name())).findFirst().orElse(null);
                if (position == null) {
                    position = positions.saveAndFlush(new StaffPosition(department, node.name(),
                            roleKey(storeId, node, principal.getId(), lowered), actor));
                    createdPositions.add(position.getId());
                }
                ids[index] = position.getId();
                owners[index] = department;
            }
            Node kept = existing.get(ids[index]);
            if (branch && node.parent() == null && kept != null) {
                parentId = kept.parentId();
            }
            placed.add(kept == null ? new Node(node.kind(), ids[index], parentId, null, null, false)
                    : kept.under(parentId));
        }

        Set<UUID> placedIds = placed.stream().map(Node::id).collect(Collectors.toSet());
        List<Node> result = new ArrayList<>();
        boolean inserted = false;
        for (Node node : before.nodes()) {
            if (!placedIds.contains(node.id())) {
                result.add(node);
            } else if (branch && node.id().equals(ids[0])) {
                result.addAll(placed);
                inserted = true;
            }
        }
        if (!inserted) {
            result.addAll(0, placed);
        }
        Current now = current(storeId);
        UUID treeId = store(storeId, normalize(result, now.departments(), now.positions(), now.employees()),
                principal.getId());
        offer.accept(json.writeValueAsString(new Undo(before.nodes(), createdDepartments, createdPositions)), treeId,
                actor);
        offers.flush();
        return response(storeId, principal, lowered);
    }

    @Transactional
    public StaffTreeResponse reject(UUID storeId, UUID offerId, AppUserPrincipal principal) {
        requireAccept(storeId, principal);
        StaffTreeOffer offer = pending(offerId);
        if (!offer.getToStore().getId().equals(storeId)) {
            throw ApiException.forbidden("Schemat odrzuca sklep, któremu go przesłano");
        }
        offer.reject(users.getReferenceById(principal.getId()));
        offers.flush();
        return response(storeId, principal, List.of());
    }

    @Transactional
    public StaffTreeResponse cancel(UUID storeId, UUID offerId, AppUserPrincipal principal) {
        StaffTreeOffer offer = pending(offerId);
        if (!offer.getFromStore().getId().equals(storeId)) {
            throw ApiException.forbidden("Propozycję wycofuje sklep, który ją wysłał");
        }
        offer.cancel(users.getReferenceById(principal.getId()));
        offers.flush();
        return response(storeId, principal, List.of());
    }

    /** Poprzedni układ, a dopisane działy i stanowiska bez osób dostają znacznik. Tylko, póki nikt nic nie zmienił. */
    @Transactional
    public StaffTreeResponse undo(UUID storeId, UUID offerId, AppUserPrincipal principal) {
        requireAccept(storeId, principal);
        StaffTreeOffer offer = offers.findById(offerId).filter(StaffTreeOffer::canUndo)
                .filter(found -> found.getToStore().getId().equals(storeId))
                .orElseThrow(() -> ApiException.notFound("Tego przyjęcia nie da się cofnąć"));
        if (!offer.getAcceptedTreeId().equals(current(storeId).versionId())) {
            throw ApiException.conflict("Drzewo zmieniono już po przyjęciu schematu, więc nie da się go cofnąć");
        }
        AppUser actor = users.getReferenceById(principal.getId());
        Undo undo = json.readValue(offer.getUndoPayload(), Undo.class);
        for (StaffPosition position : positions.findAllById(undo.positions())) {
            if (position.getDeletedAt() == null && employees.countActiveOnPosition(position.getId()) == 0) {
                position.markDeleted(actor);
            }
        }
        positions.flush();
        for (StaffDepartment department : departments.findAllById(undo.departments())) {
            if (department.getDeletedAt() == null && positions.countActiveInDepartment(department.getId()) == 0) {
                department.markDeleted(actor);
            }
        }
        departments.flush();
        store(storeId, undo.nodes(), principal.getId());
        offer.undo(actor);
        offers.flush();
        return response(storeId, principal, List.of());
    }

    @Transactional(readOnly = true)
    public int pendingOffers(UUID storeId) {
        return offers.countPendingTo(storeId);
    }

    /** Ranga nowego stanowiska ze schematu, a gdy sklep jej nie ma albo osoba nie może jej nadać, najniższa. */
    private String roleKey(UUID storeId, SchemaNode node, UUID actorId, List<String> lowered) {
        StoreRole rank = storeRoles.activeByKey(storeId, node.roleKey());
        if (rank != null && storeRoles.canGrant(actorId, rank)) {
            return rank.getKey();
        }
        StoreRole lowest = storeRoles.lowest(storeId);
        storeRoles.requireGrantable(actorId, lowest);
        lowered.add(node.name());
        return lowest.getKey();
    }

    private static List<SchemaNode> schema(Current current, UUID departmentId) {
        List<Node> branch = TeamTree.branch(current.nodes(), departmentId);
        Map<UUID, Integer> index = new HashMap<>();
        List<SchemaNode> result = new ArrayList<>();
        for (Node node : branch) {
            Integer parent = node.parentId() == null ? null : index.get(node.parentId());
            index.put(node.id(), result.size());
            if (node.kind() == Kind.DEPARTMENT) {
                result.add(new SchemaNode(node.kind(), current.departments().get(node.id()).getName(), parent, null));
            } else {
                StaffPosition position = current.positions().get(node.id());
                result.add(new SchemaNode(node.kind(), position.getName(), parent, position.getRoleKey()));
            }
        }
        return result;
    }

    private void requireAccept(UUID storeId, AppUserPrincipal principal) {
        if (!ranks.managerOrAbove(principal.getId(), storeId)) {
            throw ApiException.forbidden("Schemat zespołu przyjmuje Kierownik albo osoba wyżej");
        }
    }

    private StaffTreeOffer pending(UUID offerId) {
        return offers.findById(offerId).filter(StaffTreeOffer::isPending)
                .orElseThrow(() -> ApiException.notFound("Ta propozycja jest już nieaktualna"));
    }

    // ---------- pomocnicze ----------

    private UUID store(UUID storeId, List<Node> nodes, UUID actorId) {
        trees.findCurrent(storeId).ifPresent(StaffTree::replace);
        trees.flush();
        return trees.saveAndFlush(new StaffTree(store(storeId), json.writeValueAsString(nodes),
                users.getReferenceById(actorId))).getId();
    }

    private StaffTreeResponse response(UUID storeId, AppUserPrincipal principal, List<String> lowered) {
        Current current = current(storeId);
        List<StaffTreeResponse.Node> nodes = current.nodes().stream()
                .map(node -> new StaffTreeResponse.Node(node.kind(), node.id(), node.parentId(),
                        node.kind() == Kind.DEPARTMENT ? current.departments().get(node.id()).getName()
                                : current.positions().get(node.id()).getName(),
                        node.leaderId(), node.deputyId(), node.pinned()))
                .toList();
        List<StaffTreeResponse.Person> people = current.employees().stream()
                .map(employee -> new StaffTreeResponse.Person(employee.getId(), employee.getDisplayName(),
                        employee.getPosition().getId(), employee.getPosition().getName()))
                .toList();
        List<StaffTreeOffer> pending = offers.findPending(storeId);
        return new StaffTreeResponse(current.versionId(), nodes, people, principal.has("STAFF:EDIT"),
                principal.administers(), ranks.managerOrAbove(principal.getId(), storeId),
                pending.stream().filter(offer -> offer.getToStore().getId().equals(storeId))
                        .map(offer -> offerResponse(offer, offer.getFromStore())).toList(),
                pending.stream().filter(offer -> offer.getFromStore().getId().equals(storeId))
                        .map(offer -> offerResponse(offer, offer.getToStore())).toList(),
                lowered);
    }

    private StaffTreeResponse.Offer offerResponse(StaffTreeOffer offer, Store other) {
        List<SchemaNode> schema = Arrays.asList(json.readValue(offer.getPayload(), SchemaNode[].class));
        List<String> names = schema.stream().filter(node -> node.kind() == Kind.DEPARTMENT).map(SchemaNode::name)
                .toList();
        return new StaffTreeResponse.Offer(offer.getId(), other.getId(), other.getNumber(), other.getName(), names,
                schema.size() - names.size(), offer.getCreatedAt(),
                offer.getCreatedBy() == null ? null : offer.getCreatedBy().getDisplayName());
    }

    private static List<Node> normalize(List<Node> nodes, Map<UUID, StaffDepartment> departments,
            Map<UUID, StaffPosition> positions, List<StaffEmployee> employees) {
        Map<UUID, UUID> positionDepartments = new LinkedHashMap<>();
        positions.forEach((id, position) -> positionDepartments.put(id, position.getDepartment().getId()));
        Set<UUID> people = new HashSet<>();
        employees.forEach(employee -> people.add(employee.getId()));
        return TeamTree.normalize(nodes, departments.keySet(), positionDepartments, people);
    }

    private List<Node> read(String payload) {
        return Arrays.asList(json.readValue(payload, Node[].class));
    }

    private Store store(UUID storeId) {
        return stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
    }
}
