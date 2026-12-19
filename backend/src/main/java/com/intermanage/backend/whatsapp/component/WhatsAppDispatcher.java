package com.intermanage.backend.whatsapp.component;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.ReentrantLock;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.intake.component.DeliveryPhotoContent;
import com.intermanage.backend.intake.entity.Delivery;
import com.intermanage.backend.intake.entity.DeliveryPhoto;
import com.intermanage.backend.intake.entity.DeliveryPhotoKind;
import com.intermanage.backend.intake.repository.DeliveryPhotoRepository;
import com.intermanage.backend.intake.repository.DeliveryRepository;
import com.intermanage.backend.whatsapp.entity.WhatsAppDeliveryMessage;
import com.intermanage.backend.whatsapp.entity.WhatsAppStoreSettings;
import com.intermanage.backend.whatsapp.repository.WhatsAppDeliveryMessageRepository;
import com.intermanage.backend.whatsapp.repository.WhatsAppStoreSettingsRepository;

/**
 * Wysyła przyjęte dostawy z kolejki na grupę WhatsApp: od razu po zgłoszeniu ({@link #wakeUp()}), a zaległe co
 * {@code app.whatsapp.retry-interval}. Najpierw opis, potem zdjęcia towaru po kolei (bez zdjęć faktur i WZ: ceny
 * zakupu nie idą na grupę); po błędzie następna próba zaczyna od części, która nie doszła. Po ostatnim odstępie z {@code app.whatsapp.retry-delays} wiadomość jest porzucana.
 */
@Component
public class WhatsAppDispatcher {

    private static final Logger log = LoggerFactory.getLogger(WhatsAppDispatcher.class);
    private static final int BATCH = 20;
    /** Serwis nie umie odczytać zdjęcia: ponawianie nic nie da, reszta zdjęć idzie dalej. */
    private static final int UNREADABLE_IMAGE = 422;

    /** {@code skipped} = powód, dla którego wiadomość już nie idzie. */
    private record Plan(String skipped, String groupId, String text, List<DeliveryPhoto> photos) {
    }

    private final WhatsAppDeliveryMessageRepository messages;
    private final WhatsAppStoreSettingsRepository settings;
    private final DeliveryRepository deliveries;
    private final DeliveryPhotoRepository photos;
    private final DeliveryPhotoContent photoContent;
    private final WhatsAppClient client;
    private final TransactionTemplate transaction;
    private final List<Duration> retryDelays;
    private final ReentrantLock lock = new ReentrantLock();
    private final AtomicBoolean pending = new AtomicBoolean();

    public WhatsAppDispatcher(WhatsAppDeliveryMessageRepository messages, WhatsAppStoreSettingsRepository settings,
            DeliveryRepository deliveries, DeliveryPhotoRepository photos, DeliveryPhotoContent photoContent,
            WhatsAppClient client, TransactionTemplate transaction,
            @Value("${app.whatsapp.retry-delays}") Duration[] retryDelays) {
        this.messages = messages;
        this.settings = settings;
        this.deliveries = deliveries;
        this.photos = photos;
        this.photoContent = photoContent;
        this.client = client;
        this.transaction = transaction;
        this.retryDelays = List.of(retryDelays);
    }

    /** Wysyłka w tle: telefon magazyniera nie czeka na WhatsApp. */
    public void wakeUp() {
        Thread.ofVirtual().name("whatsapp-dispatch").start(this::sendDue);
    }

    /** Naraz wysyła jeden wątek; wywołanie w trakcie sprawia, że po wysyłce kolejka zostanie sprawdzona ponownie. */
    @Scheduled(fixedDelayString = "${app.whatsapp.retry-interval}", initialDelayString = "PT1M")
    public void sendDue() {
        if (!client.configured()) {
            return;
        }
        pending.set(true);
        while (pending.get() && lock.tryLock()) {
            try {
                while (pending.getAndSet(false)) {
                    List<WhatsAppDeliveryMessage> due;
                    do {
                        due = messages.findDue(Instant.now(), PageRequest.ofSize(BATCH));
                        due.forEach(this::send);
                    } while (!due.isEmpty());
                }
            } catch (RuntimeException e) {
                log.warn("Wysyłka dostaw na WhatsApp przerwana", e);
            } finally {
                lock.unlock();
            }
        }
    }

    private void send(WhatsAppDeliveryMessage message) {
        try {
            Plan plan = transaction.execute(status -> plan(message));
            if (plan.skipped() != null) {
                message.abandon(plan.skipped());
                messages.save(message);
                return;
            }
            for (int part = message.getPartsSent(); part <= plan.photos().size(); part++) {
                sendPart(message, plan, part);
                message.partSent();
                messages.save(message);
            }
            message.sent();
        } catch (RuntimeException e) {
            int attempt = message.getAttempts() + 1;
            Instant next = attempt <= retryDelays.size() ? Instant.now().plus(retryDelays.get(attempt - 1)) : null;
            message.attemptFailed(e instanceof WhatsAppClient.WhatsAppException ? e.getMessage()
                    : "Błąd serwera przy wysyłce", next);
            log.warn("Dostawa {} nie wyszła na WhatsApp (próba {}), kolejna: {}", message.getDeliveryId(), attempt,
                    next == null ? "brak" : next, e);
        }
        messages.save(message);
    }

    private Plan plan(WhatsAppDeliveryMessage message) {
        WhatsAppStoreSettings store = settings.findById(message.getStoreId()).orElse(null);
        if (store == null || !store.isEnabled() || store.getGroupId() == null) {
            return new Plan("Powiadomienia wyłączone przed wysyłką", null, null, List.of());
        }
        Delivery delivery = deliveries.findInStore(message.getStoreId(), message.getDeliveryId()).orElseThrow();
        // Zaczęta wiadomość idzie do końca, żeby grupa nie została z opisem bez zdjęć.
        if (delivery.isCancelled() && message.getPartsSent() == 0) {
            return new Plan("Dostawa anulowana przed wysyłką", null, null, List.of());
        }
        return new Plan(null, store.getGroupId(), DeliveryMessageText.of(delivery),
                photos.findByDeliveries(List.of(delivery.getId())).stream()
                        .filter(photo -> photo.getKind() != DeliveryPhotoKind.DOCUMENT).toList());
    }

    /** Część 0 to opis, dalej zdjęcia. */
    private void sendPart(WhatsAppDeliveryMessage message, Plan plan, int part) {
        String messageId = messageId(message.getId(), part);
        if (part == 0) {
            client.sendText(message.getStoreId(), plan.groupId(), messageId, plan.text());
            return;
        }
        DeliveryPhoto photo = plan.photos().get(part - 1);
        byte[] content = photoContent.load(photo);
        if (content == null) {
            throw new WhatsAppClient.WhatsAppException(0, "Nie udało się pobrać zdjęcia dostawy");
        }
        try {
            client.sendImage(message.getStoreId(), plan.groupId(), messageId, content, photo.getRotation());
        } catch (WhatsAppClient.WhatsAppException e) {
            if (e.getStatus() != UNREADABLE_IMAGE) {
                throw e;
            }
            log.warn("Zdjęcie dostawy {} pominięte na WhatsApp: {}", photo.getId(), e.getMessage());
        }
    }

    /** Identyfikator wiadomości WhatsApp: ten sam przy każdej próbie, więc ponowienie nie daje drugiej wiadomości. */
    public static String messageId(UUID id, int part) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256")
                    .digest((id + ":" + part).getBytes(StandardCharsets.UTF_8));
            return "3EB0" + HexFormat.of().withUpperCase().formatHex(hash, 0, 9);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
