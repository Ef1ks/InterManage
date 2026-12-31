package com.intermanage.backend.chat.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeMessage;

/** Wiadomości o sprawach i sprawy, których dotyczą ({@code chat_notice_items}). */
public interface ChatNoticeMessageRepository extends JpaRepository<ChatNoticeMessage, UUID> {

    @Query("select m from ChatNoticeMessage m join fetch m.store where m.messageId in :messageIds")
    List<ChatNoticeMessage> findOfMessages(Collection<UUID> messageIds);

    @Modifying
    @Query(value = "insert into chat_notice_items (message_id, notice_id, note) values (:messageId, :noticeId, :note)"
            + " on conflict do nothing", nativeQuery = true)
    void addItem(UUID messageId, UUID noticeId, String note);

    interface Item {
        UUID getMessageId();

        UUID getNoticeId();

        String getNote();
    }

    /** W kolejności powstania spraw. */
    @Query(value = """
            select i.message_id as messageId, i.notice_id as noticeId, i.note as note
            from chat_notice_items i join chat_notices n on n.id = i.notice_id
            where i.message_id in (:messageIds) order by n.created_at, n.id""", nativeQuery = true)
    List<Item> findItems(Collection<UUID> messageIds);

    @Query("select n from ChatNotice n left join fetch n.resolvedBy where n.id in :ids")
    List<ChatNotice> findNotices(Collection<UUID> ids);

    interface Receiver {
        UUID getMessageId();

        UUID getConversationId();

        UUID getUserId();
    }

    /** Kto dostał wiadomości o tych sprawach: jego rozmowa odświeża się, gdy sprawa się zmieni. */
    @Query(value = """
            select distinct i.message_id as messageId, m.conversation_id as conversationId, c.user_id as userId
            from chat_notice_items i join chat_messages m on m.id = i.message_id
            join chat_members c on c.conversation_id = m.conversation_id and c.removed_at is null
            where i.notice_id in (:noticeIds)""", nativeQuery = true)
    List<Receiver> findReceivers(Collection<UUID> noticeIds);
}
