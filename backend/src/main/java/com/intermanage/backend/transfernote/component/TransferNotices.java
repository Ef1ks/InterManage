package com.intermanage.backend.transfernote.component;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.context.ApplicationEventPublisher;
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
 * Zmiany MM w otwartej aplikacji i na telefonie. O tym, co ktoś ma z MM zrobić (przeliczyć, przyjąć, poprawić), pisze
 * czat ({@code TransferMatters}); tutaj idzie sama informacja, przy której nie ma nic do zrobienia.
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

    /** MM tego sklepu się zmieniły. */
    public record Changed(UUID storeId) {
    }

    /** Ekran w telefonie, który otwiera powiadomienie. */
    private static final String COUNT_SCREEN = "/transfer-count";
    private static final String LIST_SCREEN = "/transfers";
    private static final String NOTICE = "notice";

    private final UserStoreRoleRepository storeRoles;
    private final PushService push;
    private final LiveEvents live;
    private final ApplicationEventPublisher events;

    public TransferNotices(UserStoreRoleRepository storeRoles, PushService push, LiveEvents live,
            ApplicationEventPublisher events) {
        this.storeRoles = storeRoles;
        this.push = push;
        this.live = live;
        this.events = events;
    }

    /** Odświeża MM w otwartych aplikacjach podanych sklepów i sprawy o MM na czacie. */
    public void changed(UUID... storeIds) {
        for (UUID storeId : storeIds) {
            if (storeId != null) {
                live.publish(storeId, TransferNoteService.TOPIC, Map.of());
                events.publishEvent(new Changed(storeId));
            }
        }
    }

    /** Informacja w aplikacji i na telefonie, np. „MM wycofana”; {@code subject}: MM, której dotyczy. W transakcji. */
    public void inform(UUID storeId, Audience audience, UUID subject, String title, String body) {
        push.notify(recipients(storeId, audience), title, body, Map.of("url",
                audience == Audience.COUNTING ? COUNT_SCREEN : LIST_SCREEN, "storeId", storeId.toString()));
        live.publish(storeId, TransferNoteService.TOPIC, Map.of("action", NOTICE, "audience", audience.name(), "title",
                title, "body", body, "id", String.valueOf(subject)));
        events.publishEvent(new Changed(storeId));
    }

    /** W transakcji: czyta rangi sklepu. */
    public Set<UUID> recipients(UUID storeId, Audience audience) {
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
