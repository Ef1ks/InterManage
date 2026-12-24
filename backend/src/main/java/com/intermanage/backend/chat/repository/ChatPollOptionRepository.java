package com.intermanage.backend.chat.repository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatPollOption;

public interface ChatPollOptionRepository extends JpaRepository<ChatPollOption, UUID> {

    @Query("select o from ChatPollOption o where o.messageId in :messageIds order by o.messageId, o.position")
    List<ChatPollOption> findOfMessages(Collection<UUID> messageIds);
}
