package com.intermanage.backend.transfernote.component;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionLevel;
import com.intermanage.backend.auth.entity.StoreRole;
import com.intermanage.backend.auth.entity.UserStoreRole;
import com.intermanage.backend.auth.repository.UserStoreRoleRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.push.service.PushService;
import com.intermanage.backend.transfernote.service.TransferNoteService;

/**
 * Powiadomienia o MM na telefon i w otwartej aplikacji. Kto ma przeliczyć towar, dostaje je z podglądem MM, a kto ma ją
 * przyjąć albo poprawić na komputerze, z edycją. Wołać w transakcji: czyta rangi sklepu.
 */
@Component
public class TransferNotices {

    /** Kogo w sklepie dotyczy powiadomienie. */
    public enum Audience {
        /** Osoby, które liczą towar telefonem. */
        COUNTING,
        /** Osoby, które przyjmują i poprawiają MM na komputerze. */
        OFFICE,
        /** Aderon sklepu. */
        MANAGERS
    }

    /** Ekran w telefonie i widok panelu, który otwiera powiadomienie. */
    public static final String COUNT_SCREEN = "/transfer-count";
    public static final String LIST_SCREEN = "/transfers";
    private static final String NOTICE = "notice";

    private final UserStoreRoleRepository storeRoles;
    private final PushService push;
    private final LiveEvents live;

    public TransferNotices(UserStoreRoleRepository storeRoles, PushService push, LiveEvents live) {
        this.storeRoles = storeRoles;
        this.push = push;
        this.live = live;
    }

    /** Odświeża MM w otwartych aplikacjach podanych sklepów. */
    public void changed(UUID... storeIds) {
        for (UUID storeId : storeIds) {
            if (storeId != null) {
                live.publish(storeId, TransferNoteService.TOPIC, Map.of());
            }
        }
    }

    /** {@code subject}: MM, której dotyczy (powtórzony komunikat zastępuje poprzedni). */
    public void send(UUID storeId, Audience audience, UUID subject, String title, String body) {
        send(storeId, audience, subject, title, body, List.of());
    }

    /** {@code also}: osoby spoza grupy, np. autor MM. */
    public void send(UUID storeId, Audience audience, UUID subject, String title, String body,
            Collection<UUID> also) {
        push(storeId, audience, title, body, also);
        live.publish(storeId, TransferNoteService.TOPIC, Map.of("action", NOTICE, "audience", audience.name(), "title",
                title, "body", body, "id", String.valueOf(subject)));
    }

    /** Samo powiadomienie na telefon (przypomnienia). */
    public void push(UUID storeId, Audience audience, String title, String body, Collection<UUID> also) {
        Set<UUID> recipients = new LinkedHashSet<>(recipients(storeId, audience));
        also.stream().filter(user -> user != null).forEach(recipients::add);
        push.notify(recipients, title, body, Map.of("url", audience == Audience.COUNTING ? COUNT_SCREEN : LIST_SCREEN,
                "storeId", storeId.toString()));
    }

    private Set<UUID> recipients(UUID storeId, Audience audience) {
        return storeRoles.findActiveInStore(storeId).stream().filter(assigned -> hears(assigned.getRole(), audience))
                .map(UserStoreRole::getUser).map(user -> user.getId()).collect(Collectors.toSet());
    }

    private static boolean hears(StoreRole role, Audience audience) {
        if (audience == Audience.MANAGERS) {
            return role.isAdmin();
        }
        PermissionLevel level = role.effectivePermissions().get(PermissionCategory.TRANSFERS);
        return audience == Audience.OFFICE ? level == PermissionLevel.EDIT : level != null;
    }
}
