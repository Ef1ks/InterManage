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

        Integer getDurationMs();

        String getWaveform();
    }

    @Query("""
            select a.id as id, a.message.id as messageId, a.kind as kind, a.fileName as fileName,
                   a.contentType as contentType, a.sizeBytes as sizeBytes, a.width as width, a.height as height,
                   a.expiresAt as expiresAt, a.durationMs as durationMs, a.waveform as waveform
            from ChatAttachment a where a.message.id in :messageIds order by a.createdAt""")
    List<Summary> findOfMessages(Collection<UUID> messageIds);

    /** Załącznik w panelu rozmowy: z wiadomością, autorem i chwilą wysłania. */
    interface Media extends Summary {
        Instant getCreatedAt();

        UUID getAuthorId();

        String getAuthorName();
    }

    /** Multimedia rozmowy od najnowszych: bez cofniętych wiadomości, usuniętych u mnie i wygasłych zdjęć. */
    @Query("""
            select a.id as id, m.id as messageId, a.kind as kind, a.fileName as fileName,
                   a.contentType as contentType, a.sizeBytes as sizeBytes, a.width as width, a.height as height,
                   a.expiresAt as expiresAt, a.durationMs as durationMs, a.waveform as waveform,
                   m.createdAt as createdAt, au.id as authorId, au.displayName as authorName
            from ChatAttachment a join a.message m left join m.author au
            where m.conversation.id = :conversationId and m.retractedAt is null
              and (a.expiresAt is null or a.expiresAt > :now)
              and not exists (select 1 from ChatMessageHide h where h.messageId = m.id and h.userId = :userId
                  and h.removedAt is null)
            order by m.createdAt desc, a.createdAt""")
    List<Media> findMedia(UUID conversationId, UUID userId, Instant now, Limit limit);

    @Query("""
            select count(a) from ChatAttachment a join a.message m
            where m.conversation.id = :conversationId and m.retractedAt is null and a.kind = :kind
              and (a.expiresAt is null or a.expiresAt > :now)
              and not exists (select 1 from ChatMessageHide h where h.messageId = m.id and h.userId = :userId
                  and h.removedAt is null)""")
    long countMedia(UUID conversationId, UUID userId, ChatAttachmentKind kind, Instant now);

    /**
     * Przekazanie dalej: załączniki wiadomości (bez wygasłych) dopisane do nowej, bez wczytywania treści do pamięci.
     * Zdjęcie w R2 zostaje jedno (ten sam klucz) i wygasa razem z pierwszym.
     */
    @Modifying
    @Query(value = """
            insert into chat_attachments (id, message_id, kind, file_name, content_type, size_bytes, content,
                storage_key, thumbhash, width, height, duration_ms, waveform, expires_at, created_at)
            select gen_random_uuid(), :targetId, a.kind, a.file_name, a.content_type, a.size_bytes, a.content,
                a.storage_key, a.thumbhash, a.width, a.height, a.duration_ms, a.waveform, a.expires_at, a.created_at
            from chat_attachments a
            where a.message_id = :sourceId and (a.expires_at is null or a.expires_at > now())""", nativeQuery = true)
    int copyTo(UUID sourceId, UUID targetId);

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
