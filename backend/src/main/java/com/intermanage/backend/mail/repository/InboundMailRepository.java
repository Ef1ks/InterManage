package com.intermanage.backend.mail.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.mail.entity.InboundMail;

public interface InboundMailRepository extends JpaRepository<InboundMail, UUID> {

    /** Mail bez treści (do list): nadawca, temat, data i nazwy załączników. */
    interface MailHeader {
        UUID getId();

        String getFromAddress();

        String getFromName();

        String getSubject();

        Instant getSentAt();

        Instant getFetchedAt();

        String getAttachmentNames();
    }

    @Query("select m.messageId from InboundMail m where m.mailbox = :mailbox and m.messageId in :messageIds")
    List<String> findKnownMessageIds(String mailbox, Collection<String> messageIds);

    /** Maile, których żaden moduł nie przyjął (albo z błędem), pobrane od {@code since}; najnowsze pierwsze. */
    @Query("""
            select m.id as id, m.fromAddress as fromAddress, m.fromName as fromName, m.subject as subject,
                   m.sentAt as sentAt, m.fetchedAt as fetchedAt, m.attachmentNames as attachmentNames
              from InboundMail m
             where m.handler is null and m.fetchedAt >= :since
             order by m.fetchedAt desc""")
    List<MailHeader> findUnhandledSince(Instant since);

    /** Wszystkie maile (bez treści) z nadawcą, pobrane od {@code since}; korespondencję z dostawcą wybiera moduł. */
    @Query("""
            select m.id as id, m.fromAddress as fromAddress, m.fromName as fromName, m.subject as subject,
                   m.sentAt as sentAt, m.fetchedAt as fetchedAt, m.attachmentNames as attachmentNames
              from InboundMail m
             where m.fromAddress is not null and m.fetchedAt >= :since
             order by m.fetchedAt desc""")
    List<MailHeader> findHeadersSince(Instant since);
}
