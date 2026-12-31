package com.intermanage.backend.notice.service;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.EnumMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

import com.intermanage.backend.auth.entity.PermissionLevel;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.repository.UserStoreRoleRepository;
import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.chat.repository.ChatNoticeRepository;
import com.intermanage.backend.chat.repository.ChatNoticeStartRepository;
import com.intermanage.backend.chat.service.ChatNoticeService;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.notice.component.Matter;
import com.intermanage.backend.notice.component.NoticeSource;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Pilnuje spraw, które ktoś w sklepie musi załatwić ręcznie, i pisze o nich na czacie. Sprawy tego samego rodzaju, które
 * przyszły prawie razem, idą jedną wiadomością; w nocy nic nie idzie, a po dobie niezałatwione przypominają się raz.
 */
@Service
public class NoticeService {

    /** Tyle czekamy na kolejne sprawy tego samego rodzaju, zanim pójdzie wiadomość. */
    static final Duration SETTLE = Duration.ofMinutes(1);
    /** Najczęściej tak często pisze o jednym rodzaju spraw w sklepie; reszta zbiera się do następnej wiadomości. */
    static final Duration GAP = Duration.ofMinutes(5);
    static final Duration REMIND_AFTER = Duration.ofHours(24);
    static final LocalTime DAY_START = LocalTime.of(6, 0);
    static final LocalTime DAY_END = LocalTime.of(21, 0);
    /** Tak długo sprawa oznaczona ręcznie jako zrobiona nie wraca (dłużej źródła i tak jej nie oddają). */
    private static final Duration BY_HAND_KEPT = Duration.ofDays(60);

    private static final Logger log = LoggerFactory.getLogger(NoticeService.class);

    private final List<NoticeSource> sources;
    private final ChatNoticeRepository notices;
    private final ChatNoticeStartRepository start;
    private final ChatNoticeService chat;
    private final StoreRepository stores;
    private final UserStoreRoleRepository storeRoles;
    private final AppUserRepository users;
    private final TransactionTemplate transaction;

    public NoticeService(List<NoticeSource> sources, ChatNoticeRepository notices, ChatNoticeStartRepository start,
            ChatNoticeService chat, StoreRepository stores, UserStoreRoleRepository storeRoles,
            AppUserRepository users, TransactionTemplate transaction) {
        this.sources = sources;
        this.notices = notices;
        this.start = start;
        this.chat = chat;
        this.stores = stores;
        this.storeRoles = storeRoles;
        this.users = users;
        this.transaction = transaction;
    }

    /** Sprawa w obrębie sklepu. */
    private record Key(ChatNoticeKind kind, String subject) {

        private static Key of(ChatNotice notice) {
            return new Key(notice.getKind(), notice.getSubjectId());
        }
    }

    public void run(Instant now) {
        for (UUID storeId : stores.findActiveOrdered().stream().map(Store::getId).toList()) {
            run(storeId, now);
        }
    }

    /** Błąd jednego źródła nie zatrzymuje pozostałych i niczego nie oznacza jako załatwione. */
    public void run(UUID storeId, Instant now) {
        for (NoticeSource source : sources) {
            if (source.due(storeId, now)) {
                quietly(storeId, () -> sync(storeId, source, now));
            }
        }
        LocalTime time = now.atZone(StoreTime.ZONE).toLocalTime();
        if (!time.isBefore(DAY_START) && time.isBefore(DAY_END)) {
            quietly(storeId, () -> send(storeId, now));
            quietly(storeId, () -> remind(storeId, now));
        }
    }

    private void quietly(UUID storeId, Runnable work) {
        try {
            transaction.executeWithoutResult(status -> work.run());
        } catch (RuntimeException e) {
            log.warn("Sprawy na czat sklepu {}", storeId, e);
        }
    }

    private void sync(UUID storeId, NoticeSource source, Instant now) {
        List<ChatNotice> known = notices.findOpen(storeId, source.kinds());
        List<Matter> open = source.open(storeId, known, now);
        Map<Key, ChatNotice> left = new LinkedHashMap<>();
        known.forEach(notice -> left.put(Key.of(notice), notice));
        Set<Key> seen = new HashSet<>();
        List<Matter> fresh = open.stream().filter(matter -> {
            Key key = new Key(matter.kind(), matter.subject());
            return seen.add(key) && left.remove(key) == null;
        }).toList();
        if (!fresh.isEmpty()) {
            Instant from = start.moment();
            Map<Key, Instant> closed = notices.findClosedByHand(storeId, source.kinds(), now.minus(BY_HAND_KEPT))
                    .stream().collect(Collectors.toMap(Key::of, ChatNotice::getResolvedAt,
                            (first, second) -> first.isAfter(second) ? first : second));
            // Zrobiona ręcznie wraca tylko wtedy, gdy potem znów się zepsuła.
            fresh.stream().filter(matter -> !matter.since().isBefore(from))
                    .filter(matter -> {
                        Instant byHand = closed.get(new Key(matter.kind(), matter.subject()));
                        return byHand == null || matter.since().isAfter(byHand);
                    })
                    .forEach(matter -> notices.save(notice(matter, now)));
        }
        left.values().forEach(notice -> notice.resolve(source.resolvedBy(notice).map(users::getReferenceById)
                .orElse(null), now));
        notices.flush();
        chat.changed(left.values().stream().filter(notice -> notice.getSentAt() != null).map(ChatNotice::getId)
                .toList());
    }

    private static ChatNotice notice(Matter matter, Instant now) {
        return new ChatNotice(matter.storeId(), matter.kind(), matter.subject(), matter.label(), matter.detail(),
                matter.url(), now);
    }

    /** Sprawa, o której moduł mówi w chwili, gdy się stała. Ta sama, dopóki czeka, nie daje drugiej wiadomości. */
    @Transactional
    public void report(Matter matter) {
        if (notices.findOpen(matter.storeId(), matter.kind(), matter.subject()).isEmpty()) {
            notices.save(notice(matter, Instant.now()));
        }
    }

    private void send(UUID storeId, Instant now) {
        byKind(notices.findUnsent(storeId)).forEach((kind, list) -> {
            Instant last = notices.lastSent(storeId, kind);
            if (list.getFirst().getCreatedAt().isAfter(now.minus(SETTLE))
                    || last != null && last.isAfter(now.minus(GAP))) {
                return;
            }
            tell(storeId, kind, recipients(storeId, kind), kind.title(list.size()), items(list));
            list.forEach(notice -> notice.sent(now));
        });
    }

    private void remind(UUID storeId, Instant now) {
        byKind(notices.findToRemind(storeId, now.minus(REMIND_AFTER))).forEach((kind, list) -> {
            if (kind.remindsItself()) {
                return;
            }
            String title = kind.title(list.size());
            tell(storeId, kind, recipients(storeId, kind), "Przypomnienie: " + title.substring(0, 1).toLowerCase()
                    + title.substring(1), items(list));
            list.forEach(notice -> notice.reminded(now));
        });
    }

    private static Map<ChatNoticeKind, List<ChatNotice>> byKind(List<ChatNotice> list) {
        return list.stream().collect(Collectors.groupingBy(ChatNotice::getKind,
                () -> new EnumMap<>(ChatNoticeKind.class), Collectors.toList()));
    }

    private static List<ChatNoticeService.Item> items(List<ChatNotice> list) {
        return list.stream().map(notice -> new ChatNoticeService.Item(notice, null)).toList();
    }

    /** Sprawa w przypomnieniu; {@code note}: na co czeka, zamiast opisu sprawy. */
    public record Reminded(Matter matter, String note) {
    }

    /**
     * Przypomnienie, o którym decyduje moduł (MM: po dobie osobom, potem kierownikom obu sklepów). Sprawa bez wcześniejszej
     * wiadomości powstaje tutaj, żeby przypomnienie też oznaczyło się jako załatwione.
     */
    @Transactional
    public void remind(UUID storeId, Collection<UUID> recipients, String headline, List<Reminded> reminded) {
        Instant now = Instant.now();
        List<ChatNoticeService.Item> items = new ArrayList<>();
        for (Reminded one : reminded) {
            Matter matter = one.matter();
            ChatNotice notice = notices.findOpen(matter.storeId(), matter.kind(), matter.subject())
                    .orElseGet(() -> notices.save(notice(matter, now)));
            if (notice.getSentAt() == null) {
                notice.sent(now);
            }
            items.add(new ChatNoticeService.Item(notice, one.note()));
        }
        notices.flush();
        if (!items.isEmpty()) {
            tell(storeId, reminded.getFirst().matter().kind(), recipients, headline, items);
        }
    }

    private void tell(UUID storeId, ChatNoticeKind kind, Collection<UUID> recipients, String headline,
            List<ChatNoticeService.Item> items) {
        chat.send(stores.findById(storeId).orElseThrow(), kind, recipients, headline, items);
    }

    private Set<UUID> recipients(UUID storeId, ChatNoticeKind kind) {
        Set<UUID> result = new LinkedHashSet<>();
        storeRoles.findActiveInStore(storeId).stream().filter(assigned -> {
            PermissionLevel level = assigned.getRole().effectivePermissions().get(kind.category());
            return level != null && level.includes(kind.level());
        }).forEach(assigned -> result.add(assigned.getUser().getId()));
        if (kind.owners()) {
            result.addAll(users.findActiveOwnerIds());
        }
        return result;
    }
}
