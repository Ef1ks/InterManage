package com.intermanage.backend.mail.service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.mail.component.ImapInbox;
import com.intermanage.backend.mail.component.ImapInbox.RawMessage;
import com.intermanage.backend.mail.component.InboundMailHandler;
import com.intermanage.backend.mail.component.ReceivedMail;
import com.intermanage.backend.mail.entity.InboundMail;
import com.intermanage.backend.mail.repository.InboundMailRepository;
import com.intermanage.backend.mail.repository.InboundMailRepository.MailHeader;

import jakarta.mail.MessagingException;

/**
 * Poczta przychodząca: nowe maile ze skrzynki IMAP trafiają do {@code inbound_mails}, a potem po kolei do modułów
 * ({@link InboundMailHandler}), aż któryś je przyjmie. Każdy mail w osobnej transakcji: błąd odczytu jednego zostaje
 * przy nim ({@code error}) i nie zatrzymuje pozostałych. Najwyżej jedno pobieranie naraz (zadanie w tle i przycisk).
 * Ręczne odświeżenie ({@code force}) przegląda jeszcze raz maile z ostatnich {@link #RETRY_WINDOW}, których żaden
 * moduł nie przyjął, np. od hurtowni dopisanej do listy dopiero po przyjściu maila.
 */
@Service
public class InboundMailService {

    private static final Logger log = LoggerFactory.getLogger(InboundMailService.class);
    public static final Duration RETRY_WINDOW = Duration.ofDays(30);

    /** Ile maili pobrano, ile z nich przyjął któryś moduł i ile starszych wczytało się przy ponownym przejrzeniu. */
    public record FetchSummary(int fetched, int handled, int retried) {
    }

    private final ImapInbox inbox;
    private final InboundMailRepository mails;
    private final List<InboundMailHandler> handlers;
    private final TransactionTemplate transaction;
    private final ReentrantLock lock = new ReentrantLock();

    public InboundMailService(ImapInbox inbox, InboundMailRepository mails, List<InboundMailHandler> handlers,
            PlatformTransactionManager transactionManager) {
        this.inbox = inbox;
        this.mails = mails;
        this.handlers = handlers;
        this.transaction = new TransactionTemplate(transactionManager);
    }

    public boolean configured() {
        return inbox.configured();
    }

    /** Czy któryś moduł czeka na maile (zadanie w tle bez tego nie łączy się ze skrzynką). */
    public boolean anyWaiting() {
        return handlers.stream().anyMatch(InboundMailHandler::waiting);
    }

    /**
     * Pobiera nowe maile ze skrzynki i wczytuje je; z {@code force} przegląda też ponownie nieprzyjęte. 409, gdy
     * skrzynka nie jest ustawiona albo pobieranie trwa.
     */
    public FetchSummary fetch(boolean force) {
        if (!inbox.configured()) {
            throw ApiException.conflict("Skrzynka na oferty nie jest ustawiona na serwerze.");
        }
        if (!lock.tryLock()) {
            throw ApiException.conflict("Poczta jest właśnie pobierana. Spróbuj za chwilę.");
        }
        try {
            String mailbox = inbox.mailbox();
            List<RawMessage> fresh;
            try {
                fresh = inbox.fetchNew(ids -> mails.findKnownMessageIds(mailbox, ids));
            } catch (MessagingException | IOException e) {
                log.warn("Skrzynka {} niedostępna: {}", mailbox, e.getMessage());
                throw new ApiException(HttpStatus.BAD_GATEWAY,
                        "Nie udało się połączyć ze skrzynką pocztową. Spróbuj ponownie za kilka minut.");
            }
            List<UUID> older = force ? unhandledIds() : List.of();
            int handled = 0;
            for (RawMessage message : fresh) {
                if (receive(mailbox, message.messageId(), message.raw()) != null) {
                    handled++;
                }
            }
            int retried = retry(older);
            if (!fresh.isEmpty() || retried > 0) {
                log.info("Skrzynka {}: {} nowych maili, wczytane {}, ze starszych {}", mailbox, fresh.size(),
                        handled, retried);
            }
            return new FetchSummary(fresh.size(), handled, retried);
        } finally {
            lock.unlock();
        }
    }

    /** Przegląda ponownie nieprzyjęte maile z ostatnich 30 dni (bez łączenia ze skrzynką). */
    public int retryUnhandled() {
        return retry(unhandledIds());
    }

    /** Maile z ostatnich 30 dni, których żaden moduł nie przyjął. */
    public List<MailHeader> unhandled() {
        return mails.findUnhandledSince(Instant.now().minus(RETRY_WINDOW));
    }

    /**
     * Zapisuje mail i przekazuje go modułom. Zwraca nazwę modułu, który go przyjął ({@code null}: żaden albo błąd).
     * Ten sam Message-ID drugi raz niczego nie zmienia.
     */
    public String receive(String mailbox, String messageId, byte[] raw) {
        ReceivedMail received;
        try {
            received = ReceivedMail.parse(raw);
        } catch (IllegalArgumentException e) {
            received = null;
        }
        ReceivedMail parsed = received;
        UUID mailId = transaction.execute(status -> {
            if (!mails.findKnownMessageIds(mailbox, List.of(messageId)).isEmpty()) {
                return null;
            }
            InboundMail mail;
            if (parsed == null) {
                mail = new InboundMail(mailbox, messageId, null, null, null, null, raw, null);
                mail.markProcessed(null, "Nie udało się odczytać maila.");
            } else {
                String names = parsed.attachments().stream().map(ReceivedMail.Attachment::fileName)
                        .collect(Collectors.joining(", "));
                mail = new InboundMail(mailbox, messageId, parsed.fromAddress(), parsed.fromName(),
                        parsed.subject(), parsed.sentAt(), raw, names.isEmpty() ? null : names);
            }
            return mails.save(mail).getId();
        });
        if (mailId == null || parsed == null) {
            return null;
        }
        return dispatch(mailId, parsed);
    }

    private List<UUID> unhandledIds() {
        return unhandled().stream().map(MailHeader::getId).toList();
    }

    private int retry(List<UUID> ids) {
        int handled = 0;
        for (UUID id : ids) {
            byte[] raw = transaction.execute(status -> mails.findById(id).map(InboundMail::getRaw).orElse(null));
            if (raw == null) {
                continue;
            }
            ReceivedMail received;
            try {
                received = ReceivedMail.parse(raw);
            } catch (IllegalArgumentException e) {
                continue;
            }
            if (dispatch(id, received) != null) {
                handled++;
            }
        }
        return handled;
    }

    private String dispatch(UUID mailId, ReceivedMail received) {
        try {
            return transaction.execute(status -> {
                InboundMail mail = mails.findById(mailId).orElseThrow();
                for (InboundMailHandler handler : handlers) {
                    if (handler.handle(mail, received)) {
                        mail.markProcessed(handler.key(), null);
                        return handler.key();
                    }
                }
                mail.markProcessed(null, null);
                return null;
            });
        } catch (RuntimeException e) {
            log.warn("Mail {} ({}) nie został wczytany", mailId, received.subject(), e);
            transaction.executeWithoutResult(status -> mails.findById(mailId)
                    .ifPresent(mail -> mail.markProcessed(null, e.getMessage() == null ? e.toString() : e.getMessage())));
            return null;
        }
    }
}
