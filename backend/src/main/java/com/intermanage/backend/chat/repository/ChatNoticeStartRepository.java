package com.intermanage.backend.chat.repository;

import java.time.Instant;

import org.springframework.data.jpa.repository.JpaRepository;

import com.intermanage.backend.chat.entity.ChatNoticeStart;

public interface ChatNoticeStartRepository extends JpaRepository<ChatNoticeStart, Instant> {

    /** Sprawy starsze niż ta chwila są sprzed wdrożenia: nikt nie dostaje o nich wiadomości. */
    default Instant moment() {
        return findAll().stream().map(ChatNoticeStart::getStartedAt).findFirst().orElse(Instant.EPOCH);
    }
}
