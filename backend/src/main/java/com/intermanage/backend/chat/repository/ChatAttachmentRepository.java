package com.intermanage.backend.chat.repository;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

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
