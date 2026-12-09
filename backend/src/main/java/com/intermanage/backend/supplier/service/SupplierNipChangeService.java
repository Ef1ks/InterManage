package com.intermanage.backend.supplier.service;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.component.Nip;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.document.repository.DocumentRepository;
import com.intermanage.backend.document.repository.DocumentRepository.SupplierDeliveryRange;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;
import com.intermanage.backend.supplier.component.SupplierNameWords;
import com.intermanage.backend.supplier.dto.SupplierNipChanges;
import com.intermanage.backend.supplier.dto.SupplierNipLinkRequest;
import com.intermanage.backend.supplier.dto.SupplierNipLinkResponse;
import com.intermanage.backend.supplier.dto.SupplierNipSide;
import com.intermanage.backend.supplier.dto.SupplierNipSuggestion;
import com.intermanage.backend.supplier.entity.Supplier;
import com.intermanage.backend.supplier.entity.SupplierNipLink;
import com.intermanage.backend.supplier.mapper.SupplierMapper;
import com.intermanage.backend.supplier.repository.SupplierNipLinkRepository;
import com.intermanage.backend.supplier.repository.SupplierRepository;

/**
 * Zmiana NIP-u dostawcy (np. firma przeszła z jednoosobowej albo spółdzielni na sp. z o.o. i ma w systemie sklepu nowy
 * kod). Propozycje liczą się przy odczycie z listy dostawców sklepu, więc pojawiają się zaraz po imporcie listy: dwa
 * kody z różnymi, poprawnymi NIP-ami i podobną nazwą ({@link SupplierNameWords}), z których stary nie ma przyjęcia PZ
 * od {@link #STOPPED_DAYS} dni, a nowy ma. Decyzja (ten sam dostawca albo różne firmy) jest wspólna dla sklepów firmy
 * i chowa propozycję; połączone NIP-y czyta plik obrotów z portalu ({@link #linkedNips}).
 */
@Service
public class SupplierNipChangeService {

    static final int STOPPED_DAYS = 60;

    private final SupplierRepository suppliers;
    private final SupplierNipLinkRepository links;
    private final DocumentRepository documents;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final SupplierMapper mapper;

    public SupplierNipChangeService(SupplierRepository suppliers, SupplierNipLinkRepository links,
            DocumentRepository documents, StoreRepository stores, AppUserRepository users, SupplierMapper mapper) {
        this.suppliers = suppliers;
        this.links = links;
        this.documents = documents;
        this.stores = stores;
        this.users = users;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public SupplierNipChanges changes(UUID storeId) {
        Store store = store(storeId);
        List<Supplier> imported = suppliers.findImported(storeId);
        List<SupplierNipLink> decisions = links.findActive(store.companyKey());
        Set<String> decided = new HashSet<>();
        decisions.forEach(link -> decided.add(pair(link.getOldNip(), link.getNewNip())));
        return new SupplierNipChanges(suggestions(storeId, imported, decided), responses(decisions, imported));
    }

    @Transactional
    public SupplierNipChanges decide(UUID storeId, SupplierNipLinkRequest request, UUID userId) {
        Store store = store(storeId);
        String oldNip = Nip.parse(request.oldNip(), "oldNip");
        String newNip = Nip.parse(request.newNip(), "newNip");
        if (oldNip.equals(newNip)) {
            throw ApiException.badRequest("Stary i nowy NIP są takie same");
        }
        boolean exists = links.findActive(store.companyKey()).stream()
                .anyMatch(link -> pair(link.getOldNip(), link.getNewNip()).equals(pair(oldNip, newNip)));
        if (exists) {
            throw ApiException.conflict("O tej parze NIP-ów już zdecydowano");
        }
        links.save(new SupplierNipLink(store.companyKey(), oldNip, newNip, request.sameSupplier(), user(userId)));
        return changes(storeId);
    }

    /** Cofnięcie decyzji (znacznik): para wraca do propozycji, a połączenie przestaje działać. */
    @Transactional
    public SupplierNipChanges delete(UUID storeId, UUID id, UUID userId) {
        link(storeId, id).markDeleted(user(userId));
        return changes(storeId);
    }

    @Transactional
    public SupplierNipChanges restore(UUID storeId, UUID id) {
        Store store = store(storeId);
        SupplierNipLink link = link(storeId, id);
        if (link.getDeletedAt() == null) {
            return changes(storeId);
        }
        boolean taken = links.findActive(store.companyKey()).stream()
                .anyMatch(other -> pair(other.getOldNip(), other.getNewNip())
                        .equals(pair(link.getOldNip(), link.getNewNip())));
        if (taken) {
            throw ApiException.conflict("O tej parze NIP-ów zdecydowano ponownie");
        }
        link.restore();
        links.flush();
        return changes(storeId);
    }

    /** NIP -> wszystkie NIP-y połączone z nim (także przez kolejne zmiany), bez niego samego. */
    @Transactional(readOnly = true)
    public Map<String, Set<String>> linkedNips(UUID storeId) {
        Map<String, Set<String>> neighbours = new HashMap<>();
        links.findActive(store(storeId).companyKey()).stream().filter(SupplierNipLink::isSameSupplier)
                .forEach(link -> {
                    neighbours.computeIfAbsent(link.getOldNip(), key -> new HashSet<>()).add(link.getNewNip());
                    neighbours.computeIfAbsent(link.getNewNip(), key -> new HashSet<>()).add(link.getOldNip());
                });
        Map<String, Set<String>> linked = new HashMap<>();
        for (String nip : neighbours.keySet()) {
            Set<String> group = new LinkedHashSet<>();
            Deque<String> queue = new ArrayDeque<>(List.of(nip));
            while (!queue.isEmpty()) {
                String next = queue.poll();
                if (group.add(next)) {
                    queue.addAll(neighbours.getOrDefault(next, Set.of()));
                }
            }
            group.remove(nip);
            linked.put(nip, group);
        }
        return linked;
    }

    private List<SupplierNipSuggestion> suggestions(UUID storeId, List<Supplier> imported, Set<String> decided) {
        Map<String, SupplierDeliveryRange> ranges = new HashMap<>();
        documents.findSupplierDeliveryRanges(storeId).forEach(range -> ranges.put(range.getSupplierCode(), range));
        Map<Supplier, Set<String>> words = new HashMap<>();
        imported.forEach(supplier -> words.put(supplier, SupplierNameWords.of(supplier.getName())));
        Map<String, Integer> frequency = SupplierNameWords.frequency(words.values());

        LocalDateTime stoppedBefore = LocalDate.now(StoreTime.ZONE).minusDays(STOPPED_DAYS).atStartOfDay();
        List<Supplier> candidates = imported.stream()
                .filter(supplier -> Nip.isValid(digits(supplier.getNip())) && ranges.containsKey(supplier.getCode()))
                .sorted(Comparator.comparing(Supplier::getCode)).toList();
        List<SupplierNipSuggestion> found = new ArrayList<>();
        Set<String> seen = new HashSet<>(decided);
        for (int i = 0; i < candidates.size(); i++) {
            for (int j = i + 1; j < candidates.size(); j++) {
                Supplier a = candidates.get(i);
                Supplier b = candidates.get(j);
                String nipA = digits(a.getNip());
                String nipB = digits(b.getNip());
                if (nipA.equals(nipB) || seen.contains(pair(nipA, nipB))) {
                    continue;
                }
                SupplierDeliveryRange rangeA = ranges.get(a.getCode());
                SupplierDeliveryRange rangeB = ranges.get(b.getCode());
                boolean aOlder = rangeA.getLastDelivery().isBefore(rangeB.getLastDelivery());
                Supplier oldSupplier = aOlder ? a : b;
                Supplier newSupplier = aOlder ? b : a;
                SupplierDeliveryRange oldRange = aOlder ? rangeA : rangeB;
                SupplierDeliveryRange newRange = aOlder ? rangeB : rangeA;
                if (!oldRange.getLastDelivery().isBefore(stoppedBefore)
                        || newRange.getLastDelivery().isBefore(stoppedBefore)) {
                    continue;
                }
                Set<String> common = SupplierNameWords.similar(words.get(a), words.get(b), frequency);
                if (!common.isEmpty()) {
                    seen.add(pair(nipA, nipB));
                    found.add(new SupplierNipSuggestion(side(oldSupplier, oldRange), side(newSupplier, newRange),
                            List.copyOf(common)));
                }
            }
        }
        found.sort(Comparator.comparing((SupplierNipSuggestion s) -> s.newSupplier().lastDelivery()).reversed());
        return found;
    }

    private List<SupplierNipLinkResponse> responses(List<SupplierNipLink> decisions, List<Supplier> imported) {
        Map<String, String> names = new HashMap<>();
        imported.stream().sorted(Comparator.comparing(Supplier::getCode)).forEach(supplier -> {
            String nip = digits(supplier.getNip());
            if (nip != null) {
                names.putIfAbsent(nip, supplier.getName());
            }
        });
        return decisions.stream().map(link -> mapper.toResponse(link, names.get(link.getOldNip()),
                names.get(link.getNewNip()))).toList();
    }

    private static SupplierNipSide side(Supplier supplier, SupplierDeliveryRange range) {
        return new SupplierNipSide(supplier.getId(), supplier.getCode(), supplier.getName(), digits(supplier.getNip()),
                range.getFirstDelivery().toLocalDate(), range.getLastDelivery().toLocalDate());
    }

    /** Para bez kolejności. */
    private static String pair(String a, String b) {
        return a.compareTo(b) < 0 ? a + "|" + b : b + "|" + a;
    }

    private static String digits(String nip) {
        return nip == null ? null : nip.replaceAll("\\D", "");
    }

    private SupplierNipLink link(UUID storeId, UUID id) {
        return links.findOfCompany(store(storeId).companyKey(), id)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono decyzji o NIP-ach"));
    }

    private Store store(UUID storeId) {
        return stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono sklepu"));
    }

    private AppUser user(UUID userId) {
        return userId != null ? users.getReferenceById(userId) : null;
    }
}
