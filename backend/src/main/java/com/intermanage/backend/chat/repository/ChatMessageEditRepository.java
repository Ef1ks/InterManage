package com.intermanage.backend.chat.repository;

import java.util.UUID;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.chat.entity.ChatMessageEdit;

public interface ChatMessageEditRepository extends JpaRepository<ChatMessageEdit, UUID> {
}
