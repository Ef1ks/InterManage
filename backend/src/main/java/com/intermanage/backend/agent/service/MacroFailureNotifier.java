package com.intermanage.backend.agent.service;

import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Service;

import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionLevel;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.repository.UserStoreRoleRepository;
import com.intermanage.backend.push.service.PushService;
import com.intermanage.backend.store.entity.Store;

/** Błąd makra z automatu: push do właścicieli aplikacji i osób z edycją agenta w sklepie. */
@Service
public class MacroFailureNotifier {

    private static final int MESSAGE_LENGTH = 300;

    private final AppUserRepository users;
    private final UserStoreRoleRepository storeRoles;
    private final PushService push;

    public MacroFailureNotifier(AppUserRepository users, UserStoreRoleRepository storeRoles, PushService push) {
        this.users = users;
        this.storeRoles = storeRoles;
        this.push = push;
    }

    /** {@code what}: tytuł bez sklepu, {@code hint}: co trzeba zrobić. W transakcji wołającego. */
    public void notify(Store store, String what, String resultMessage, String hint) {
        Set<UUID> recipients = new LinkedHashSet<>(users.findActiveOwnerIds());
        storeRoles.findActiveInStore(store.getId()).stream()
                .filter(assignment -> assignment.getRole().effectivePermissions()
                        .get(PermissionCategory.STORE_AGENT) == PermissionLevel.EDIT)
                .forEach(assignment -> recipients.add(assignment.getUser().getId()));
        String message = resultMessage == null ? "Makro zatrzymało się bez opisu." : resultMessage.strip();
        if (message.length() > MESSAGE_LENGTH) {
            message = message.substring(0, MESSAGE_LENGTH) + "…";
        }
        push.notify(recipients, what + " · sklep " + store.getNumber(), store.getName() + ": " + message + "\n" + hint,
                Map.of());
    }
}
