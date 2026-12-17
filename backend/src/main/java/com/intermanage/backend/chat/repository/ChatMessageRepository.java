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

import com.intermanage.backend.chat.entity.ChatMessage;

public interface ChatMessageRepository extends JpaRepository<ChatMessage, UUID> {

    /** Wiadomości przed chwilą {@code before}, od najnowszej. */
    @Query("""
            select m from ChatMessage m left join fetch m.author left join fetch m.retractedBy
            left join fetch m.replyTo r left join fetch r.author left join fetch m.contactUser
            where m.conversation.id = :conversationId and m.createdAt < :before
            order by m.createdAt desc, m.id desc""")
    List<ChatMessage> findPage(UUID conversationId, Instant before, Limit limit);

    /** Ostatnie wiadomości rozmowy (bez cofniętych) do szukania: treść jest zaszyfrowana, więc szuka serwis. */
    @Query("""
            select m from ChatMessage m left join fetch m.author
            where m.conversation.id = :conversationId and m.retractedAt is null
            order by m.createdAt desc, m.id desc""")
    List<ChatMessage> findSearchable(UUID conversationId, Limit limit);

    @Query("""
            select m from ChatMessage m join fetch m.conversation c left join fetch c.store
            left join fetch m.author where m.id = :id""")
    Optional<ChatMessage> findWithConversation(UUID id);

    /** Wiadomość już zapisana z tym identyfikatorem nadawcy (ponowiona wysyłka). */
    @Query("select m from ChatMessage m where m.author.id = :authorId and m.clientId = :clientId")
    Optional<ChatMessage> findByClientId(UUID authorId, UUID clientId);

    // ---------------------------------------------------------------- szyfrowanie starych wiadomości (ChatEncryptionJob)

    interface PlainBody {
        UUID getId();

        String getBody();
    }

    /** Wiadomości z jawną treścią (sprzed szyfrowania), paczką. */
    @Query(value = """
            select id, body from chat_messages where body not like 'enc1:%' order by id limit :limit""",
            nativeQuery = true)
    List<PlainBody> findPlain(int limit);

    /** Podmienia jawną treść na zaszyfrowaną; wiersz już zaszyfrowany zostaje. */
    @Modifying
    @Query(value = "update chat_messages set body = :body where id = :id and body not like 'enc1:%'",
            nativeQuery = true)
    int sealBody(UUID id, String body);

    /**
     * Czy {@code userId} dostał kartę osoby {@code contactId} (niecofniętą) w rozmowie, którą widzi: jest jej członkiem
     * albo to czat sklepu z {@code storeIds}.
     */
    @Query(value = """
            select exists (
                select 1 from chat_messages m join chat_conversations c on c.id = m.conversation_id
                where m.contact_user_id = :contactId and m.retracted_at is null and c.deleted_at is null
                  and ((c.kind = 'STORE' and c.store_id in (:storeIds))
                    or (c.kind <> 'STORE' and exists (select 1 from chat_members cm where cm.conversation_id = c.id
                        and cm.user_id = :userId and cm.removed_at is null))))""", nativeQuery = true)
    boolean isContactSharedWith(UUID contactId, UUID userId, Collection<UUID> storeIds);
}
