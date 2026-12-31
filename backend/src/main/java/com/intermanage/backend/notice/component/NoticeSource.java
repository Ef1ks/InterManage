package com.intermanage.backend.notice.component;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeKind;

/**
 * Moduł mówi, które jego sprawy czekają teraz na osobę. {@code NoticeService} co minutę porównuje je z wysłanymi: nowa
 * daje wiadomość na czacie, a ta, której już nie ma, oznacza się jako załatwiona.
 */
public interface NoticeSource {

    Set<ChatNoticeKind> kinds();

    /**
     * Otwarte sprawy sklepu, w transakcji. {@code known}: sprawy tych rodzajów, o których już wiadomo; rodzaj zgłaszany
     * zdarzeniem ({@code NoticeService.report}) oddaje z nich te, które dalej czekają.
     */
    List<Matter> open(UUID storeId, List<ChatNotice> known, Instant now);

    /** Kto załatwił sprawę, której już nie ma wśród otwartych; puste = nie wiadomo. */
    default Optional<UUID> resolvedBy(ChatNotice notice) {
        return Optional.empty();
    }

    /** Czy sprawdzać sklep w tym przebiegu (droższe źródła nie muszą co minutę). */
    default boolean due(UUID storeId, Instant now) {
        return true;
    }
}
