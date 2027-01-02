package com.intermanage.backend.chat.component;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

import com.intermanage.backend.chat.dto.ChatDtos;
import com.intermanage.backend.chat.entity.ChatNotice;

/** Moduł, który umie ponowić to, co stanęło, podaje przycisk do wiadomości o takiej sprawie. */
public interface NoticeRetries {

    /**
     * Stan sprawy teraz. {@code detail}: powód ostatniego błędu (puste = jak w wiadomości), {@code progress}: ponowienie
     * już czeka albo działa, {@code retry}: przycisk ponowienia (puste = nie da się stąd).
     */
    record State(String detail, String progress, ChatDtos.NoticeRetry retry) {
    }

    /** Po id sprawy; bez spraw, których ten moduł nie ponawia. */
    Map<UUID, State> states(Collection<ChatNotice> open);
}
