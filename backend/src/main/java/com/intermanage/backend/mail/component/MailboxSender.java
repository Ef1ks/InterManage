package com.intermanage.backend.mail.component;

import java.io.UnsupportedEncodingException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Properties;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.Transport;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

/**
 * Wysyłka ze skrzynki ofert (tej samej, którą czyta {@link ImapInbox}), a nie z adresu powiadomień: odpowiedź
 * dostawcy wraca na nią i widać ją w aplikacji. SMTP tego samego konta (OVH: {@code ssl0.ovh.net}, 465 po SSL, 587
 * przez STARTTLS), kopia trafia do folderu wysłanych (bez niej skrzynka w poczcie www nie pokazuje wysłanego maila).
 */
@Component
public class MailboxSender {

    private static final Logger log = LoggerFactory.getLogger(MailboxSender.class);

    /** Wysłany mail: nagłówek Message-ID (do wątku) i adres nadawcy. */
    public record Sent(String messageId, String from) {
    }

    /** Serwer nie przyjął maila (zły adres, logowanie, sieć). */
    public static class Failure extends RuntimeException {
        public Failure(String message, Throwable cause) {
            super(message, cause);
        }
    }

    private final String host;
    private final int port;
    private final String imapHost;
    private final int imapPort;
    private final String username;
    private final String password;
    private final String fromName;
    private final String sentFolder;
    private final Duration timeout;

    public MailboxSender(@Value("${app.mail.inbox.smtp-host:}") String host,
            @Value("${app.mail.inbox.smtp-port:465}") int port,
            @Value("${app.mail.inbox.host:}") String imapHost,
            @Value("${app.mail.inbox.port:993}") int imapPort,
            @Value("${app.mail.inbox.username:}") String username,
            @Value("${app.mail.inbox.password:}") String password,
            @Value("${app.mail.inbox.from-name:}") String fromName,
            @Value("${app.mail.inbox.sent-folder:Sent}") String sentFolder,
            @Value("${app.mail.inbox.timeout:PT30S}") Duration timeout) {
        this.imapHost = imapHost == null ? "" : imapHost.strip();
        this.host = host == null || host.isBlank() ? this.imapHost : host.strip();
        this.port = port;
        this.imapPort = imapPort;
        this.username = username == null ? "" : username.strip();
        this.password = password;
        this.fromName = fromName == null ? "" : fromName.strip();
        this.sentFolder = sentFolder == null ? "" : sentFolder.strip();
        this.timeout = timeout;
    }

    public boolean configured() {
        return !host.isEmpty() && !username.isEmpty() && password != null && !password.isEmpty();
    }

    /** Adres, z którego idą maile (login skrzynki); {@code null}, gdy skrzynka nie jest ustawiona. */
    public String address() {
        return configured() ? username.toLowerCase() : null;
    }

    /**
     * Mail tekstowy. {@code inReplyTo} i {@code references} (Message-ID maila, na który odpowiadamy) wiążą go
     * z wątkiem u odbiorcy; {@code senderName} to podpis nadawcy obok adresu (np. nazwa sklepu).
     */
    public Sent send(String to, String subject, String text, String inReplyTo, List<String> references,
            String senderName) {
        if (!configured()) {
            throw new Failure("Skrzynka do wysyłki nie jest ustawiona", null);
        }
        String millis = String.valueOf(timeout.toMillis());
        Properties properties = new Properties();
        properties.put("mail.smtp.host", host);
        properties.put("mail.smtp.port", String.valueOf(port));
        properties.put("mail.smtp.auth", "true");
        if (port == 465) {
            properties.put("mail.smtp.ssl.enable", "true");
        } else {
            properties.put("mail.smtp.starttls.enable", "true");
            properties.put("mail.smtp.starttls.required", "true");
        }
        properties.put("mail.smtp.ssl.checkserveridentity", "true");
        properties.put("mail.smtp.connectiontimeout", millis);
        properties.put("mail.smtp.timeout", millis);
        properties.put("mail.smtp.writetimeout", millis);
        Session session = Session.getInstance(properties);
        try {
            MimeMessage message = new MimeMessage(session);
            String name = senderName != null && !senderName.isBlank() ? senderName.strip() : fromName;
            message.setFrom(name.isEmpty() ? new InternetAddress(username)
                    : new InternetAddress(username, name, StandardCharsets.UTF_8.name()));
            message.setRecipients(Message.RecipientType.TO, InternetAddress.parse(to, true));
            message.setSubject(subject, StandardCharsets.UTF_8.name());
            message.setText(text, StandardCharsets.UTF_8.name());
            message.setSentDate(new java.util.Date());
            if (inReplyTo != null) {
                message.setHeader("In-Reply-To", inReplyTo);
            }
            if (references != null && !references.isEmpty()) {
                message.setHeader("References", String.join(" ", references));
            }
            message.saveChanges();
            try (Transport transport = session.getTransport("smtp")) {
                transport.connect(host, port, username, password);
                transport.sendMessage(message, message.getAllRecipients());
            }
            copyToSent(message);
            return new Sent(message.getMessageID(), username.toLowerCase());
        } catch (MessagingException | UnsupportedEncodingException e) {
            throw new Failure("Serwer poczty nie przyjął maila: " + e.getMessage(), e);
        }
    }

    /** Kopia w folderze wysłanych; jej brak nie cofa wysyłki. */
    private void copyToSent(MimeMessage message) {
        if (sentFolder.isEmpty() || imapHost.isEmpty()) {
            return;
        }
        Properties properties = new Properties();
        String millis = String.valueOf(timeout.toMillis());
        properties.put("mail.imaps.connectiontimeout", millis);
        properties.put("mail.imaps.timeout", millis);
        properties.put("mail.imaps.ssl.checkserveridentity", "true");
        try (Store store = Session.getInstance(properties).getStore("imaps")) {
            store.connect(imapHost, imapPort, username, password);
            Folder folder = store.getFolder(sentFolder);
            if (!folder.exists()) {
                folder = store.getFolder("INBOX." + sentFolder);
            }
            if (folder.exists()) {
                message.setFlag(jakarta.mail.Flags.Flag.SEEN, true);
                folder.appendMessages(new Message[] {message});
            } else {
                log.warn("Brak folderu wysłanych {} w skrzynce {}", sentFolder, username);
            }
        } catch (MessagingException e) {
            log.warn("Nie udało się zapisać kopii wysłanego maila w {}: {}", sentFolder, e.getMessage());
        }
    }
}
