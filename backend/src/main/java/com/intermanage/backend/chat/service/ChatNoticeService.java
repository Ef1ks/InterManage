package com.intermanage.backend.chat.service;

import java.time.Instant;
import java.util.Collection;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.chat.component.ChatCrypto;
import com.intermanage.backend.chat.component.ChatExtras;
import com.intermanage.backend.chat.dto.ChatDtos;
import com.intermanage.backend.chat.entity.ChatConversation;
import com.intermanage.backend.chat.entity.ChatMember;
import com.intermanage.backend.chat.entity.ChatMessage;
import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.chat.entity.ChatNoticeMessage;
import com.intermanage.backend.chat.repository.ChatConversationRepository;
import com.intermanage.backend.chat.repository.ChatMemberRepository;
import com.intermanage.backend.chat.repository.ChatMessageRepository;
import com.intermanage.backend.chat.repository.ChatMuteRepository;
import com.intermanage.backend.chat.repository.ChatNoticeMessageRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.push.service.PushService;
import com.intermanage.backend.store.entity.Store;

/**
 * Wiadomości od aplikacji w rozmowie „Intermanage”: każdy odbiorca dostaje swoją, z odnośnikami do spraw. Treść jest też
 * zwykłym tekstem, więc widać ją w podglądzie rozmowy, powiadomieniu i starszej aplikacji mobilnej. O czym i kiedy
 * pisać, decyduje {@code notice.service.NoticeService}.
 */
@Service
public class ChatNoticeService {

    /** Tyle spraw wymienia treść wiadomości; karta w rozmowie ma wszystkie. */
    private static final int LISTED = 10;
    /** Tyle spraw mieści się w powiadomieniu na telefon. */
    private static final int PUSHED = 3;

    private final ChatService chat;
    private final ChatConversationRepository conversations;
    private final ChatMemberRepository members;
    private final ChatMessageRepository messages;
    private final ChatNoticeMessageRepository noticeMessages;
    private final ChatMuteRepository mutes;
    private final ChatExtras extras;
    private final ChatCrypto crypto;
    private final AppUserRepository users;
    private final LiveEvents live;
    private final PushService push;

    public ChatNoticeService(ChatService chat, ChatConversationRepository conversations, ChatMemberRepository members,
            ChatMessageRepository messages, ChatNoticeMessageRepository noticeMessages, ChatMuteRepository mutes,
            ChatExtras extras, ChatCrypto crypto, AppUserRepository users, LiveEvents live, PushService push) {
        this.chat = chat;
        this.conversations = conversations;
        this.members = members;
        this.messages = messages;
        this.noticeMessages = noticeMessages;
        this.mutes = mutes;
        this.extras = extras;
        this.crypto = crypto;
        this.users = users;
        this.live = live;
        this.push = push;
    }

    /** Sprawa w wiadomości; {@code note} zastępuje w niej opis sprawy. */
    public record Item(ChatNotice notice, String note) {

        String text() {
            String detail = note != null ? note : notice.getDetail();
            return notice.getLabel() + (detail == null ? "" : ": " + detail);
        }
    }

    /** Osobna wiadomość dla każdego odbiorcy, w jego rozmowie „Intermanage”. */
    @Transactional
    public void send(Store store, ChatNoticeKind kind, Collection<UUID> userIds, String headline, List<Item> items) {
        for (AppUser user : users.findAllById(Set.copyOf(userIds))) {
            if (user.isEnabled() && !items.isEmpty()) {
                send(store, kind, user, headline, items);
            }
        }
    }

    private void send(Store store, ChatNoticeKind kind, AppUser user, String headline, List<Item> items) {
        // Osoba z jednym sklepem wie, o który chodzi.
        String title = user.isOwner() || user.getStores().size() > 1 ? "Sklep " + store.getNumber() + ": " + headline
                : headline;
        ChatConversation conversation = conversation(user);
        UUID conversationId = conversation.getId();
        ChatMessage message = messages.saveAndFlush(new ChatMessage(conversation, null, crypto.sealText(title + "\n"
                + listed(items, LISTED, "\n") + (kind.computerOnly() ? "\nZałatwisz to na komputerze." : "")), null));
        noticeMessages.saveAndFlush(new ChatNoticeMessage(message.getId(), store, kind));
        items.forEach(item -> noticeMessages.addItem(message.getId(), item.notice().getId(), item.note()));

        conversation.touch(message.getCreatedAt());
        Set<UUID> audience = Set.of(user.getId());
        conversations.startReadingAt(conversationId, audience, message.getCreatedAt().minusMillis(1));
        if (!live.connected(audience).isEmpty()) {
            conversations.markDelivered(conversationId, audience, message.getCreatedAt());
        }
        String url = items.size() == 1 ? items.getFirst().notice().getUrl() : kind.url();
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("messageId", message.getId());
        fields.put("authorName", ChatConversation.SYSTEM_NAME);
        fields.put("title", title);
        fields.put("mentioned", List.of());
        fields.put("preview", listed(items, PUSHED, ", "));
        fields.put("kind", conversation.getKind().name());
        fields.put("storeId", store.getId());
        fields.put("url", url);
        chat.announce(conversation, audience, "message", fields);
        notifyPhone(conversation, store, kind, user, title, items);
    }

    /** Dotknięcie otwiera od razu ekran sprawy, a gdy telefon go nie ma, rozmowę. */
    private void notifyPhone(ChatConversation conversation, Store store, ChatNoticeKind kind, AppUser user,
            String title, List<Item> items) {
        Set<UUID> recipient = Set.of(user.getId());
        // Wiadomość nie ma autora, więc wyciszyć można tylko rozmowę.
        if (!mutes.findMuting(recipient, conversation.getId(), conversation.getId()).isEmpty()
                || !extras.archiving(recipient, conversation.getId()).isEmpty()) {
            return;
        }
        // page: jedna sprawa, np. MM, którą telefon otworzy od razu na liście towarów.
        push.notify(recipient, title, listed(items, PUSHED, "\n")
                        + (kind.computerOnly() ? "\nZałatwisz to na komputerze." : ""),
                Map.of("url", kind.mobileUrl() != null ? kind.mobileUrl() : "/chat/" + conversation.getId(),
                        "page", items.size() == 1 ? items.getFirst().notice().getUrl() : kind.url(),
                        "storeId", store.getId().toString(), "conversationId", conversation.getId().toString()));
    }

    private static String listed(List<Item> items, int limit, String separator) {
        return items.stream().limit(limit).map(Item::text).collect(Collectors.joining(separator))
                + (items.size() > limit ? separator + "i jeszcze " + (items.size() - limit) : "");
    }

    private ChatConversation conversation(AppUser user) {
        String key = ChatConversation.systemKey(user.getId());
        return conversations.findSystem(key).orElseGet(() -> {
            conversations.lockDirect(key);
            return conversations.findSystem(key).orElseGet(() -> {
                ChatConversation created = conversations.saveAndFlush(ChatConversation.system(user.getId()));
                members.saveAndFlush(new ChatMember(created, user, null));
                return created;
            });
        });
    }

    /** Sprawy załatwione albo otwarte z powrotem: wiadomości o nich odświeżają się u odbiorców. */
    @Transactional
    public void changed(Collection<UUID> noticeIds) {
        if (noticeIds.isEmpty()) {
            return;
        }
        for (ChatNoticeMessageRepository.Receiver receiver : noticeMessages.findReceivers(noticeIds)) {
            live.publishToUsers(Set.of(receiver.getUserId()), "chat", Map.of("type", "notice", "conversationId",
                    receiver.getConversationId(), "messageId", receiver.getMessageId()));
        }
    }

    /**
     * „Oznacz jako zrobione” ({@code done}) i cofnięcie: dla spraw, których końca aplikacja nie widzi (makro poprawione
     * ręcznie w Mercalys). Zmienia się u wszystkich, którzy dostali wiadomość.
     */
    @Transactional
    public ChatDtos.Message finish(UUID userId, UUID messageId, boolean done) {
        AppUser me = chat.user(userId);
        ChatMessage message = chat.message(me, messageId);
        List<ChatNotice> list = noticeMessages.findNotices(noticeMessages.findItems(List.of(messageId)).stream()
                .map(ChatNoticeMessageRepository.Item::getNoticeId).toList());
        if (list.isEmpty() || !list.stream().allMatch(notice -> notice.getKind().closedByHand())) {
            throw ApiException.badRequest("Ta sprawa sama oznaczy się jako zrobiona, gdy ktoś ją załatwi");
        }
        Instant now = Instant.now();
        Set<UUID> changed = new HashSet<>();
        for (ChatNotice notice : list) {
            if (done && notice.getResolvedAt() == null) {
                notice.resolveByHand(me, now);
                changed.add(notice.getId());
            } else if (!done && notice.isByHand()) {
                notice.reopen();
                changed.add(notice.getId());
            }
        }
        noticeMessages.flush();
        changed(changed);
        return chat.toMessage(message, me);
    }
}
