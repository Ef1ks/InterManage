package com.intermanage.backend.mail.component;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import jakarta.mail.BodyPart;
import jakarta.mail.MessagingException;
import jakarta.mail.Multipart;
import jakarta.mail.Part;
import jakarta.mail.Session;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;
import jakarta.mail.internet.MimeUtility;

/**
 * Odczytany mail przychodzący: nadawca, temat, data, treść tekstowa i załączniki (z zagnieżdżonych części
 * multipart). Powstaje z całej treści maila (RFC 822), więc tak samo z IMAP-a, jak przy ponownym wczytaniu z bazy.
 */
public record ReceivedMail(String messageId, String fromAddress, String fromName, String subject, Instant sentAt,
        String text, List<Attachment> attachments) {

    /** Załącznik: nazwa pliku (zdekodowana), typ MIME bez parametrów i bajty. */
    public record Attachment(String fileName, String contentType, byte[] content) {
    }

    private static final Session SESSION = Session.getInstance(new Properties());

    public static ReceivedMail parse(byte[] raw) {
        try {
            MimeMessage message = new MimeMessage(SESSION, new ByteArrayInputStream(raw));
            String fromAddress = null;
            String fromName = null;
            if (message.getFrom() != null && message.getFrom().length > 0
                    && message.getFrom()[0] instanceof InternetAddress address) {
                fromAddress = address.getAddress() == null ? null : address.getAddress().toLowerCase();
                fromName = address.getPersonal();
            }
            List<Attachment> attachments = new ArrayList<>();
            StringBuilder text = new StringBuilder();
            collect(message, attachments, text);
            Instant sentAt = message.getSentDate() == null ? null : message.getSentDate().toInstant();
            return new ReceivedMail(message.getMessageID(), fromAddress, fromName, message.getSubject(), sentAt,
                    text.toString(), List.copyOf(attachments));
        } catch (MessagingException | IOException e) {
            throw new IllegalArgumentException("Nie udało się odczytać maila: " + e.getMessage(), e);
        }
    }

    private static void collect(Part part, List<Attachment> attachments, StringBuilder text)
            throws MessagingException, IOException {
        if (part.isMimeType("multipart/*") && part.getContent() instanceof Multipart multipart) {
            for (int i = 0; i < multipart.getCount(); i++) {
                BodyPart child = multipart.getBodyPart(i);
                collect(child, attachments, text);
            }
            return;
        }
        String fileName = part.getFileName();
        if (fileName != null) {
            String contentType = part.getContentType() == null ? "application/octet-stream"
                    : part.getContentType().split(";")[0].strip().toLowerCase();
            try (var input = part.getInputStream()) {
                attachments.add(new Attachment(MimeUtility.decodeText(fileName), contentType, input.readAllBytes()));
            }
        } else if (part.isMimeType("text/plain") && text.isEmpty()) {
            text.append(part.getContent());
        }
    }
}
