package com.intermanage.backend.layout.service;

import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.layout.dto.PageLayoutContent;
import com.intermanage.backend.layout.dto.PageLayoutVersion;
import com.intermanage.backend.layout.dto.PageLayoutsResponse;
import com.intermanage.backend.layout.entity.PageLayout;
import com.intermanage.backend.layout.entity.PageLayoutStore;
import com.intermanage.backend.layout.entity.StorePageLayout;
import com.intermanage.backend.layout.mapper.PageLayoutMapper;
import com.intermanage.backend.layout.repository.PageLayoutRepository;
import com.intermanage.backend.layout.repository.PageLayoutStoreRepository;
import com.intermanage.backend.layout.repository.StorePageLayoutRepository;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

import tools.jackson.databind.json.JsonMapper;

/** Wygląd aplikacji (menu, kafelki, nazwy) w sklepach: zapis, historia i cofanie. Zmienia go tylko właściciel. */
@Service
public class PageLayoutService {

    private static final Limit HISTORY = Limit.of(50);

    private final PageLayoutRepository layouts;
    private final PageLayoutStoreRepository saves;
    private final StorePageLayoutRepository current;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final PageLayoutMapper mapper;
    private final JsonMapper json;

    public PageLayoutService(PageLayoutRepository layouts, PageLayoutStoreRepository saves,
            StorePageLayoutRepository current, StoreRepository stores, AppUserRepository users,
            PageLayoutMapper mapper, JsonMapper json) {
        this.layouts = layouts;
        this.saves = saves;
        this.current = current;
        this.stores = stores;
        this.users = users;
        this.mapper = mapper;
        this.json = json;
    }

    @Transactional(readOnly = true)
    public PageLayoutsResponse forStores(Collection<UUID> storeIds) {
        Map<UUID, UUID> active = active(storeIds);
        Map<UUID, PageLayoutContent> contents = layouts.findAllById(Set.copyOf(active.values())).stream()
                .collect(Collectors.toMap(PageLayout::getId, this::content));
        return new PageLayoutsResponse(active, contents);
    }

    /** Ostatnie zapisy, od najnowszego. */
    @Transactional(readOnly = true)
    public List<PageLayoutVersion> history() {
        List<PageLayout> recent = layouts.findAllByOrderByCreatedAtDesc(HISTORY);
        Map<UUID, List<PageLayoutStore>> covered = saves
                .findByLayoutIdIn(recent.stream().map(PageLayout::getId).toList()).stream()
                .collect(Collectors.groupingBy(save -> save.getLayout().getId()));
        Map<UUID, UUID> active = active(stores.findAllOrdered().stream().map(Store::getId).toList());
        return recent.stream().map(layout -> {
            List<Store> inStores = covered.getOrDefault(layout.getId(), List.of()).stream()
                    .map(PageLayoutStore::getStore).toList();
            return mapper.toVersion(layout, inStores.stream().map(Store::getNumber).sorted().toList(),
                    inStores.stream().map(Store::getId).filter(id -> layout.getId().equals(active.get(id))).toList(),
                    content(layout));
        }).toList();
    }

    /** Nowa wersja w jednym sklepie albo ({@code storeId} puste) we wszystkich. */
    @Transactional
    public List<PageLayoutVersion> save(UUID storeId, PageLayoutContent content, UUID ownerId) {
        List<Store> targets = storeId == null ? stores.findAllOrdered()
                : List.of(stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie ma takiego sklepu")));
        Map<UUID, UUID> before = active(targets.stream().map(Store::getId).toList());
        PageLayout layout = layouts.save(new PageLayout(json.writeValueAsString(content), storeId == null,
                users.getReferenceById(ownerId)));
        saves.saveAll(targets.stream()
                .map(store -> new PageLayoutStore(layout, store, before.get(store.getId()))).toList());
        targets.forEach(store -> use(store.getId(), layout.getId()));
        layouts.flush();
        return history();
    }

    /** Sklepy, które dalej mają tę wersję, wracają do poprzedniej; zmienionych później nie rusza. */
    @Transactional
    public List<PageLayoutVersion> undo(UUID layoutId, UUID ownerId) {
        PageLayout layout = layouts.findById(layoutId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej wersji wyglądu"));
        List<PageLayoutStore> covered = saves.findByLayoutIdIn(List.of(layoutId));
        Map<UUID, UUID> active = active(covered.stream().map(save -> save.getStore().getId()).toList());
        List<PageLayoutStore> toRestore = covered.stream()
                .filter(save -> layoutId.equals(active.get(save.getStore().getId()))).toList();
        if (toRestore.isEmpty()) {
            throw ApiException.conflict("Ta wersja nie obowiązuje już w żadnym sklepie, więc nie ma czego cofnąć");
        }
        AppUser owner = users.getReferenceById(ownerId);
        toRestore.forEach(save -> use(save.getStore().getId(), save.getPreviousLayoutId()));
        layout.undo(owner);
        layouts.flush();
        return history();
    }

    private void use(UUID storeId, UUID layoutId) {
        current.findById(storeId).ifPresentOrElse(row -> row.setLayoutId(layoutId),
                () -> current.save(new StorePageLayout(storeId, layoutId)));
    }

    /** Sklep → obowiązująca wersja; sklep z układem domyślnym jest pominięty. */
    private Map<UUID, UUID> active(Collection<UUID> storeIds) {
        Map<UUID, UUID> own = new HashMap<>();
        current.findAllById(storeIds).forEach(row -> own.put(row.getStoreId(), row.getLayoutId()));
        UUID shared = own.size() == storeIds.size() ? null
                : layouts.findFirstByAllStoresTrueAndUndoneAtIsNullOrderByCreatedAtDesc().map(PageLayout::getId)
                        .orElse(null);
        Map<UUID, UUID> result = new LinkedHashMap<>();
        for (UUID storeId : storeIds) {
            UUID layoutId = own.containsKey(storeId) ? own.get(storeId) : shared;
            if (layoutId != null) {
                result.put(storeId, layoutId);
            }
        }
        return result;
    }

    private PageLayoutContent content(PageLayout layout) {
        return json.readValue(layout.getContent(), PageLayoutContent.class);
    }
}
