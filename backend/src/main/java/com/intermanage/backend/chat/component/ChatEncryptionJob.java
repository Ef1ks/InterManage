package com.intermanage.backend.chat.component;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.chat.repository.ChatAttachmentRepository;
import com.intermanage.backend.chat.repository.ChatMessageRepository;

/**
 * Po starcie szyfruje w tle wiadomości i pliki czatu zapisane jawnie (sprzed szyfrowania albo z serwera bez klucza),
 * paczkami, każda we własnej transakcji. Nie w migracji Flyway, bo wiadomości i plików może być dużo, a migracja
 * blokuje start. Do czasu zaszyfrowania wiersz czyta się jak dotąd ({@link ChatCrypto} rozpoznaje jawne dane).
 */
@Component
public class ChatEncryptionJob {

    private static final Logger log = LoggerFactory.getLogger(ChatEncryptionJob.class);
    private static final int MESSAGE_BATCH = 500;
    private static final int FILE_BATCH = 20;

    private final ChatCrypto crypto;
    private final ChatMessageRepository messages;
    private final ChatAttachmentRepository attachments;
    private final TransactionTemplate transaction;

    public ChatEncryptionJob(ChatCrypto crypto, ChatMessageRepository messages, ChatAttachmentRepository attachments,
            TransactionTemplate transaction) {
        this.crypto = crypto;
        this.messages = messages;
        this.attachments = attachments;
        this.transaction = transaction;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void sealOnStart() {
        if (!crypto.enabled()) {
            log.warn("Czat zapisuje treść jawnie: serwer nie ma APP_SECRET_KEY");
            return;
        }
        Thread.ofVirtual().name("chat-encryption").start(() -> {
            try {
                int sealed = sealAll();
                if (sealed > 0) {
                    log.info("Zaszyfrowano stare wiersze czatu: {}", sealed);
                }
            } catch (RuntimeException e) {
                log.warn("Nie udało się zaszyfrować starych wiadomości czatu (ponowi się przy następnym starcie)", e);
            }
        });
    }

    /** Szyfruje wszystko, co jeszcze jest jawne; zwraca liczbę zaszyfrowanych wierszy. */
    public int sealAll() {
        int total = 0;
        while (true) {
            Integer done = transaction.execute(status -> {
                List<ChatMessageRepository.PlainBody> batch = messages.findPlain(MESSAGE_BATCH);
                batch.forEach(row -> messages.sealBody(row.getId(), crypto.sealText(row.getBody())));
                return batch.size();
            });
            total += done == null ? 0 : done;
            if (done == null || done < MESSAGE_BATCH) {
                break;
            }
        }
        while (true) {
            Integer done = transaction.execute(status -> {
                List<UUID> ids = attachments.findPlainIds(FILE_BATCH);
                // Po jednym pliku naraz w pamięci: pliki mają do 10 MB.
                ids.forEach(id -> attachments.findContent(id).ifPresent(row ->
                        attachments.sealContent(id, crypto.sealFile(row.getContent()))));
                return ids.size();
            });
            total += done == null ? 0 : done;
            if (done == null || done < FILE_BATCH) {
                break;
            }
        }
        return total;
    }
}
