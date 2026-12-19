package com.intermanage.backend.whatsapp.service;

import java.util.List;
import java.util.UUID;
import java.util.function.Supplier;

import org.springframework.context.event.EventListener;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;

import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.intake.service.DeliveryIntakeService;
import com.intermanage.backend.whatsapp.component.WhatsAppClient;
import com.intermanage.backend.whatsapp.component.WhatsAppDispatcher;
import com.intermanage.backend.whatsapp.dto.WhatsAppGroup;
import com.intermanage.backend.whatsapp.dto.WhatsAppSettingsRequest;
import com.intermanage.backend.whatsapp.dto.WhatsAppStatusResponse;
import com.intermanage.backend.whatsapp.entity.WhatsAppDeliveryMessage;
import com.intermanage.backend.whatsapp.entity.WhatsAppStoreSettings;
import com.intermanage.backend.whatsapp.mapper.WhatsAppMapper;
import com.intermanage.backend.whatsapp.repository.WhatsAppDeliveryMessageRepository;
import com.intermanage.backend.whatsapp.repository.WhatsAppStoreSettingsRepository;

/**
 * Powiadomienia o przyjętych dostawach na grupę WhatsApp sklepu: połączenie konta kodem QR, wybór grupy i kolejka.
 * Rozmowy z serwisem WhatsApp idą poza transakcją.
 */
@Service
public class WhatsAppService {

    private final WhatsAppClient client;
    private final WhatsAppDispatcher dispatcher;
    private final WhatsAppStoreSettingsRepository settings;
    private final WhatsAppDeliveryMessageRepository messages;
    private final WhatsAppMapper mapper;

    public WhatsAppService(WhatsAppClient client, WhatsAppDispatcher dispatcher,
            WhatsAppStoreSettingsRepository settings, WhatsAppDeliveryMessageRepository messages,
            WhatsAppMapper mapper) {
        this.client = client;
        this.dispatcher = dispatcher;
        this.settings = settings;
        this.messages = messages;
        this.mapper = mapper;
    }

    public WhatsAppStatusResponse status(UUID storeId) {
        WhatsAppClient.Session session = null;
        if (client.configured()) {
            try {
                session = client.session(storeId);
            } catch (WhatsAppClient.WhatsAppException e) {
                session = new WhatsAppClient.Session("UNAVAILABLE", null, null, null, e.getMessage());
            }
        }
        return response(storeId, session);
    }

    public WhatsAppStatusResponse connect(UUID storeId) {
        return response(storeId, call(() -> client.connect(storeId)));
    }

    /** Rozłączenie konta czyści też grupę: następne konto może do niej nie należeć. */
    public WhatsAppStatusResponse disconnect(UUID storeId, UUID userId) {
        WhatsAppClient.Session session = call(() -> client.disconnect(storeId));
        WhatsAppStoreSettings store = store(storeId);
        store.update(null, null, false, userId);
        settings.save(store);
        return response(storeId, session);
    }

    public List<WhatsAppGroup> groups(UUID storeId) {
        return call(() -> client.groups(storeId));
    }

    public WhatsAppStatusResponse save(UUID storeId, WhatsAppSettingsRequest request, UUID userId) {
        WhatsAppStoreSettings store = store(storeId);
        String groupId = request.groupId() == null || request.groupId().isBlank() ? null : request.groupId();
        if (request.enabled() && groupId == null) {
            throw ApiException.badRequest("Wybierz grupę, na którą mają iść dostawy");
        }
        String groupName = store.getGroupName();
        if (groupId == null) {
            groupName = null;
        } else if (!groupId.equals(store.getGroupId())) {
            groupName = groups(storeId).stream().filter(group -> group.id().equals(groupId)).findFirst()
                    .orElseThrow(() -> ApiException.badRequest("Połączone konto nie należy do tej grupy")).name();
        }
        store.update(groupId, groupName, request.enabled(), userId);
        settings.save(store);
        return status(storeId);
    }

    public void sendTest(UUID storeId) {
        String groupId = store(storeId).getGroupId();
        if (groupId == null) {
            throw ApiException.badRequest("Najpierw wybierz grupę");
        }
        call(() -> {
            client.sendText(storeId, groupId, WhatsAppDispatcher.messageId(UUID.randomUUID(), 0),
                    "Wiadomość testowa z retilo. Tu będą przychodzić przyjęte dostawy ze zdjęciami.");
            return null;
        });
    }

    /** W transakcji zgłoszenia: dostawa i jej wiadomość zapisują się razem albo wcale. */
    @EventListener
    @Transactional
    public void enqueue(DeliveryIntakeService.DeliverySubmitted event) {
        if (client.configured() && settings.findById(event.storeId()).filter(WhatsAppStoreSettings::isEnabled)
                .isPresent()) {
            messages.save(new WhatsAppDeliveryMessage(event.storeId(), event.deliveryId()));
        }
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterSubmitted(DeliveryIntakeService.DeliverySubmitted event) {
        dispatcher.wakeUp();
    }

    private WhatsAppStoreSettings store(UUID storeId) {
        return settings.findById(storeId).orElseGet(() -> new WhatsAppStoreSettings(storeId));
    }

    private WhatsAppStatusResponse response(UUID storeId, WhatsAppClient.Session session) {
        return mapper.toStatus(client.configured(), session, store(storeId),
                messages.findFirstByStoreIdOrderByCreatedAtDesc(storeId).orElse(null), messages.countWaiting(storeId));
    }

    private static <T> T call(Supplier<T> action) {
        try {
            return action.get();
        } catch (WhatsAppClient.WhatsAppException e) {
            throw new ApiException(e.getStatus() == 409 ? HttpStatus.CONFLICT : HttpStatus.SERVICE_UNAVAILABLE,
                    e.getMessage());
        }
    }
}
