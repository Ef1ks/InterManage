package com.intermanage.backend.chat.repository;

import java.util.Optional;
import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;

import com.intermanage.backend.chat.entity.ChatSoundFile;

public interface ChatSoundFileRepository extends JpaRepository<ChatSoundFile, UUID> {

    @Query("select s from ChatSoundFile s where s.userId = :userId and s.deletedAt is null")
    Optional<ChatSoundFile> findActiveOf(UUID userId);

    @Query("select s from ChatSoundFile s where s.id = :id and s.userId = :userId")
    Optional<ChatSoundFile> findOf(UUID userId, UUID id);
}
