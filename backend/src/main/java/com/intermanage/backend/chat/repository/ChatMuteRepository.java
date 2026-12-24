package com.intermanage.backend.chat.repository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatMute;

public interface ChatMuteRepository extends JpaRepository<ChatMute, UUID> {

    /** Obowiązujące wyciszenia (bez tych, którym minął czas). */
    @Query("""
            select m from ChatMute m where m.userId = :userId and m.removedAt is null
              and (m.mutedUntil is null or m.mutedUntil > instant)
            order by m.createdAt""")
    List<ChatMute> findActive(UUID userId);

    /** Niezamknięty wiersz wyciszenia, także po upływie czasu (przed nowym trzeba go zamknąć, pilnuje tego indeks). */
    @Query("""
            select m from ChatMute m
            where m.userId = :userId and m.kind = :kind and m.targetId = :targetId and m.removedAt is null""")
    Optional<ChatMute> findOpen(UUID userId, ChatMute.Kind kind, UUID targetId);

    /** Kto z podanych wyciszył tę rozmowę albo autora wiadomości. */
    @Query("""
            select distinct m.userId from ChatMute m
            where m.userId in :userIds and m.removedAt is null
              and (m.mutedUntil is null or m.mutedUntil > instant)
              and ((m.kind = com.intermanage.backend.chat.entity.ChatMute.Kind.CONVERSATION
                      and m.targetId = :conversationId)
                or (m.kind = com.intermanage.backend.chat.entity.ChatMute.Kind.USER and m.targetId = :authorId))""")
    List<UUID> findMuting(Collection<UUID> userIds, UUID conversationId, UUID authorId);
}
