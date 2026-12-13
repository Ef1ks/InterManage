package com.intermanage.backend.mail.component;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Date;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Function;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import jakarta.mail.FetchProfile;
import jakarta.mail.Folder;
import jakarta.mail.Message;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.Store;
import jakarta.mail.UIDFolder;
import jakarta.mail.search.ComparisonTerm;
import jakarta.mail.search.ReceivedDateTerm;

/**
 * Skrzynka pocztowa przez IMAP (SSL, np. OVH: {@code ssl0.ovh.net:993}). Folder otwieramy tylko do odczytu, więc
 * maile zostają w skrzynce nieruszone (także nieprzeczytane); który już wczytaliśmy, rozpoznajemy po Message-ID
 * w bazie. Przeglądamy tylko maile z ostatnich {@code app.mail.inbox.lookback}, żeby rosnąca skrzynka nie
 * spowalniała sprawdzania.
 */
@Component
public class ImapInbox {

    /** Mail ze skrzynki: Message-ID (albo zastępczy z treści) i cała treść RFC 822. */
    public record RawMessage(String messageId, byte[] raw) {
    }

    private final String host;
    private final int port;
    private final String username;
    private final String password;
    private final String folderName;
    private final Duration lookback;
    private final Duration timeout;

    public ImapInbox(@Value("${app.mail.inbox.host:}") String host,
            @Value("${app.mail.inbox.port:993}") int port,
            @Value("${app.mail.inbox.username:}") String username,
            @Value("${app.mail.inbox.password:}") String password,
            @Value("${app.mail.inbox.folder:INBOX}") String folderName,
            @Value("${app.mail.inbox.lookback:P7D}") Duration lookback,
            @Value("${app.mail.inbox.timeout:PT30S}") Duration timeout) {
        this.host = host == null ? "" : host.strip();
        this.port = port;
        this.username = username == null ? "" : username.strip();
        this.password = password;
        this.folderName = folderName;
        this.lookback = lookback;
        this.timeout = timeout;
    }

    public boolean configured() {
        return !host.isEmpty() && !username.isEmpty() && password != null && !password.isEmpty();
    }

    /** Adres skrzynki zapisywany przy mailu: login (u OVH to adres e-mail). */
    public String mailbox() {
        return username.toLowerCase();
    }

    /**
     * Maile z ostatnich dni, których Message-ID nie zna {@code known} (dostaje wszystkie identyfikatory z folderu,
     * zwraca te już zapisane). Treść pobieramy tylko dla nowych.
     */
    public List<RawMessage> fetchNew(Function<Collection<String>, Collection<String>> known)
            throws MessagingException, IOException {
        Properties properties = new Properties();
        String millis = String.valueOf(timeout.toMillis());
        properties.put("mail.store.protocol", "imaps");
        properties.put("mail.imaps.host", host);
        properties.put("mail.imaps.port", String.valueOf(port));
        properties.put("mail.imaps.ssl.checkserveridentity", "true");
        properties.put("mail.imaps.connectiontimeout", millis);
        properties.put("mail.imaps.timeout", millis);
        properties.put("mail.imaps.writetimeout", millis);
        Session session = Session.getInstance(properties);
        try (Store store = session.getStore("imaps")) {
            store.connect(host, port, username, password);
            Folder folder = store.getFolder(folderName);
            folder.open(Folder.READ_ONLY);
            try {
                Date since = Date.from(Instant.now().minus(lookback));
                Message[] messages = folder.search(new ReceivedDateTerm(ComparisonTerm.GE, since));
                FetchProfile profile = new FetchProfile();
                profile.add(FetchProfile.Item.ENVELOPE);
                profile.add(UIDFolder.FetchProfileItem.UID);
                profile.add("Message-ID");
                folder.fetch(messages, profile);

                Map<String, Message> byId = new LinkedHashMap<>();
                for (Message message : messages) {
                    byId.putIfAbsent(messageId(message), message);
                }
                if (byId.isEmpty()) {
                    return List.of();
                }
                Set<String> seen = new HashSet<>(known.apply(byId.keySet()));
                List<RawMessage> result = new ArrayList<>();
                for (Map.Entry<String, Message> entry : byId.entrySet()) {
                    if (!seen.contains(entry.getKey())) {
                        ByteArrayOutputStream out = new ByteArrayOutputStream();
                        entry.getValue().writeTo(out);
                        result.add(new RawMessage(entry.getKey(), out.toByteArray()));
                    }
                }
                return result;
            } finally {
                folder.close(false);
            }
        }
    }

    /** Message-ID z nagłówka; bez niego zastępczy z nadawcy, tematu i daty (ten sam mail da ten sam). */
    private static String messageId(Message message) throws MessagingException {
        String[] header = message.getHeader("Message-ID");
        if (header != null && header.length > 0 && !header[0].isBlank()) {
            return header[0].strip();
        }
        String key = String.valueOf(message.getFrom() == null ? "" : List.of(message.getFrom())) + '|'
                + message.getSubject() + '|' + message.getSentDate() + '|' + message.getReceivedDate();
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            return "<bez-id-" + HexFormat.of().formatHex(hash, 0, 16) + "@intermanage>";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
