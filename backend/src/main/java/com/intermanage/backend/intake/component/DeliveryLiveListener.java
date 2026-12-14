package com.intermanage.backend.intake.component;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;

import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.intake.entity.Delivery;

import jakarta.persistence.PostPersist;
import jakarta.persistence.PostUpdate;

/**
 * Każdy zapis dostawy (zgłoszenie z telefonu, potwierdzenie, faktura z automatu albo AI, podgląd, zapis i zamknięcie
 * przez agenta sklepu) daje wiadomość na żywo {@code deliveries}: „Nowe dostawy” odświeżają się od razu, bez czekania
 * na odświeżenie co minutę. Jedna wiadomość na sklep i transakcję (automat zmienia kilka dostaw naraz), po
 * zatwierdzeniu.
 */
@Component
public class DeliveryLiveListener {

    /** Klucz zasobu transakcji: sklepy, które w niej już dostały wiadomość. */
    private static final Object STORES = new Object();

    private final LiveEvents liveEvents;

    public DeliveryLiveListener(LiveEvents liveEvents) {
        this.liveEvents = liveEvents;
    }

    @PostPersist
    @PostUpdate
    void changed(Delivery delivery) {
        UUID storeId = delivery.getStoreId();
        if (storeId == null || !firstInTransaction(storeId)) {
            return;
        }
        liveEvents.publish(storeId, "deliveries", Map.of());
    }

    @SuppressWarnings("unchecked")
    private static boolean firstInTransaction(UUID storeId) {
        if (!TransactionSynchronizationManager.isSynchronizationActive()) {
            return true;
        }
        Set<UUID> sent = (Set<UUID>) TransactionSynchronizationManager.getResource(STORES);
        if (sent == null) {
            sent = new HashSet<>();
            TransactionSynchronizationManager.bindResource(STORES, sent);
            TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
                @Override
                public void afterCompletion(int status) {
                    TransactionSynchronizationManager.unbindResourceIfPossible(STORES);
                }
            });
        }
        return sent.add(storeId);
    }
}
