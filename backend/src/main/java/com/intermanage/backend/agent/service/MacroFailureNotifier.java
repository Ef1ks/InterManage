package com.intermanage.backend.agent.service;

import java.time.Instant;

import org.springframework.stereotype.Service;

import com.intermanage.backend.agent.component.MacroNoticeRetries;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.notice.component.Matter;
import com.intermanage.backend.notice.service.NoticeService;
import com.intermanage.backend.store.entity.Store;

/**
 * Automat serwera, który stanął: wiadomość na czacie do właścicieli aplikacji i osób z edycją agenta w sklepie. Kolejne
 * błędy tego samego automatu nie dają nowych wiadomości; sprawa zamyka się, gdy znów się uda ({@link MacroMatters}).
 */
@Service
public class MacroFailureNotifier {

    private final NoticeService notices;

    public MacroFailureNotifier(NoticeService notices) {
        this.notices = notices;
    }

    /** {@code what}: co stanęło, {@code hint}: co trzeba zrobić. W transakcji wołającego. */
    public void notify(Store store, AgentMacroKind kind, String what, String resultMessage, String hint) {
        String reason = MacroNoticeRetries.reason(resultMessage);
        notices.report(new Matter(store.getId(), ChatNoticeKind.MACRO_STORE, kind.name(), what,
                (reason.length() > 300 ? reason.substring(0, 300) + "…" : reason) + "\n" + hint,
                ChatNoticeKind.MACRO_STORE.url(), Instant.now()));
    }
}
