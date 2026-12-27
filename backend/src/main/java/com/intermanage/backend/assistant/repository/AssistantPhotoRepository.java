package com.intermanage.backend.assistant.repository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.assistant.entity.AssistantPhoto;

public interface AssistantPhotoRepository extends JpaRepository<AssistantPhoto, UUID> {

    /** Zdjęcie rozmowy bez samego pliku. */
    interface Summary {
        UUID getId();

        UUID getMessageId();

        String getReading();

        String getContentType();

        String getFileName();
    }

    @Query("""
            select p.id as id, p.messageId as messageId, p.reading as reading, p.contentType as contentType,
                p.fileName as fileName
            from AssistantPhoto p join AssistantMessage m on m.id = p.messageId
            where m.conversationId = :conversationId
            order by p.messageId, p.position""")
    List<Summary> findByConversation(UUID conversationId);

    /** Zdjęcie widzi tylko autor rozmowy, w sklepie, w którym ją prowadził. */
    @Query("""
            select p from AssistantPhoto p
            join AssistantMessage m on m.id = p.messageId
            join AssistantConversation c on c.id = m.conversationId
            where p.id = :id and c.storeId = :storeId and c.userId = :userId""")
    Optional<AssistantPhoto> findOwn(UUID storeId, UUID userId, UUID id);
}
