package com.intermanage.backend.chat.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.domain.Limit;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatAttachment;
import com.intermanage.backend.chat.entity.ChatAttachmentKind;

public interface ChatAttachmentRepository extends JpaRepository<ChatAttachment, UUID> {

    /** Opis załącznika bez treści, do list wiadomości. */
    interface Summary {
        UUID getId();

        UUID getMessageId();

        ChatAttachmentKind getKind();

        String getFileName();

        String getContentType();

        long getSizeBytes();

        Integer getWidth();

        Integer getHeight();

        Instant getExpiresAt();
    }

    @Query("""
            select a.id as id, a.message.id as messageId, a.kind as kind, a.fileName as fileName,
                   a.contentType as contentType, a.sizeBytes as sizeBytes, a.width as width, a.height as height,
                   a.expiresAt as expiresAt
            from ChatAttachment a where a.message.id in :messageIds order by a.createdAt""")
    List<Summary> findOfMessages(Collection<UUID> messageIds);

    /** Załącznik w panelu rozmowy: z wiadomością, autorem i chwilą wysłania. */
    interface Media extends Summary {
        Instant getCreatedAt();

        UUID getAuthorId();

        String getAuthorName();
    }

    /** Multimedia rozmowy od najnowszych: bez cofniętych wiadomości i wygasłych zdjęć. */
    @Query("""
            select a.id as id, m.id as messageId, a.kind as kind, a.fileName as fileName,
                   a.contentType as contentType, a.sizeBytes as sizeBytes, a.width as width, a.height as height,
                   a.expiresAt as expiresAt, m.createdAt as createdAt, au.id as authorId,
                   au.displayName as authorName
            from ChatAttachment a join a.message m left join m.author au
            where m.conversation.id = :conversationId and m.retractedAt is null
              and (a.expiresAt is null or a.expiresAt > :now)
            order by m.createdAt desc, a.createdAt""")
    List<Media> findMedia(UUID conversationId, Instant now, Limit limit);

    @Query("""
            select count(a) from ChatAttachment a join a.message m
            where m.conversation.id = :conversationId and m.retractedAt is null and a.kind = :kind
              and (a.expiresAt is null or a.expiresAt > :now)""")
    long countMedia(UUID conversationId, ChatAttachmentKind kind, Instant now);

    @Query("""
            select a from ChatAttachment a join fetch a.message m join fetch m.conversation c left join fetch c.store
            where a.id = :id""")
    Optional<ChatAttachment> findWithMessage(UUID id);

    // ---------------------------------------------------------------- szyfrowanie starych plików (ChatEncryptionJob)

    /** Pliki w bazie bez znacznika szyfrowania ({@code IMENC1}), paczką (pliki mają do 10 MB, więc małą). */
    @Query(value = """
            select id from chat_attachments
            where content is not null and substring(content from 1 for 6) <> decode('494d454e4331', 'hex')
            order by id limit :limit""", nativeQuery = true)
    List<UUID> findPlainIds(int limit);

    interface PlainContent {
        UUID getId();

        byte[] getContent();
    }

    @Query(value = "select id, content from chat_attachments where id = :id", nativeQuery = true)
    Optional<PlainContent> findContent(UUID id);

    /** Podmienia jawny plik na zaszyfrowany; plik już zaszyfrowany zostaje. */
    @Modifying
    @Query(value = """
            update chat_attachments set content = :content
            where id = :id and substring(content from 1 for 6) <> decode('494d454e4331', 'hex')""",
            nativeQuery = true)
    int sealContent(UUID id, byte[] content);
}
