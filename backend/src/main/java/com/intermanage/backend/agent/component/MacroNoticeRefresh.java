package com.intermanage.backend.agent.component;

import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.event.TransactionPhase;
import org.springframework.transaction.event.TransactionalEventListener;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.agent.service.AgentMacroService;
import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.chat.repository.ChatNoticeRepository;
import com.intermanage.backend.chat.service.ChatNoticeService;

/** Koniec makra: otwarte wiadomości o makrach sklepu odświeżają się (nowy powód, znowu „Spróbuj ponownie”). */
@Component
public class MacroNoticeRefresh {

    private static final Logger log = LoggerFactory.getLogger(MacroNoticeRefresh.class);

    private final ChatNoticeRepository notices;
    private final ChatNoticeService chat;
    private final TransactionTemplate transaction;

    public MacroNoticeRefresh(ChatNoticeRepository notices, ChatNoticeService chat,
            TransactionTemplate transaction) {
        this.notices = notices;
        this.chat = chat;
        this.transaction = transaction;
    }

    @TransactionalEventListener(phase = TransactionPhase.AFTER_COMMIT)
    public void afterMacro(AgentMacroService.MacroEnded event) {
        Thread.ofVirtual().name("macro-notices-" + event.jobId()).start(() -> {
            try {
                transaction.executeWithoutResult(status -> chat.changed(notices.findOpen(event.storeId(),
                                Set.of(ChatNoticeKind.MACRO_DATA, ChatNoticeKind.MACRO_STORE)).stream()
                        .filter(notice -> notice.getSentAt() != null).map(ChatNotice::getId).toList()));
            } catch (RuntimeException e) {
                log.warn("Wiadomości o makrach sklepu {}", event.storeId(), e);
            }
        });
    }
}
