package com.intermanage.backend.chat.component;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Component;

import com.intermanage.backend.chat.dto.ChatDtos;
import com.intermanage.backend.chat.entity.ChatConversationState;
import com.intermanage.backend.chat.entity.ChatKind;
import com.intermanage.backend.chat.entity.ChatMessage;
import com.intermanage.backend.chat.entity.ChatMessagePin;
import com.intermanage.backend.chat.entity.ChatNotice;
import com.intermanage.backend.chat.entity.ChatNoticeMessage;
import com.intermanage.backend.chat.entity.ChatPollOption;
import com.intermanage.backend.chat.entity.ChatStar;
import com.intermanage.backend.chat.repository.ChatConversationStateRepository;
import com.intermanage.backend.chat.repository.ChatMessagePinRepository;
import com.intermanage.backend.chat.repository.ChatNoticeMessageRepository;
import com.intermanage.backend.chat.repository.ChatPollOptionRepository;
import com.intermanage.backend.chat.repository.ChatPollVoteRepository;
import com.intermanage.backend.chat.repository.ChatStarRepository;

/**
 * Dodatki do wiadomości i rozmów na listach czatu: gwiazdki, ankiety z głosami, sprawy z wiadomości od aplikacji,
 * przypięte wiadomości i układ listy konta (przypięte, archiwum, oznaczone jako nieprzeczytane). Same odczyty; zmiany robi {@code ChatActionsService}.
 */
@Component
public class ChatExtras {

    private final ChatStarRepository stars;
    private final ChatPollOptionRepository options;
    private final ChatPollVoteRepository votes;
    private final ChatMessagePinRepository pins;
    private final ChatConversationStateRepository states;
    private final ChatNoticeMessageRepository notices;
    private final NoticeRetries retries;
    private final ChatCrypto crypto;

    public ChatExtras(ChatStarRepository stars, ChatPollOptionRepository options, ChatPollVoteRepository votes,
            ChatMessagePinRepository pins, ChatConversationStateRepository states,
            ChatNoticeMessageRepository notices, NoticeRetries retries, ChatCrypto crypto) {
        this.stars = stars;
        this.options = options;
        this.votes = votes;
        this.pins = pins;
        this.states = states;
        this.notices = notices;
        this.retries = retries;
        this.crypto = crypto;
    }

    /** Które z wiadomości mają moją gwiazdkę. */
    public Set<UUID> starred(UUID userId, Collection<UUID> messageIds) {
        return stars.findActive(userId, messageIds).stream().map(ChatStar::getMessageId).collect(Collectors.toSet());
    }

    /** Ankiety wśród wiadomości z odpowiedziami i głosami; {@code avatarUrls} daje zdjęcia głosujących. */
    public Map<UUID, ChatDtos.Poll> polls(List<ChatMessage> messages, UUID meId,
            Function<Collection<UUID>, Map<UUID, String>> avatarUrls) {
        Map<UUID, ChatMessage> polls = messages.stream().filter(ChatMessage::isPoll)
                .collect(Collectors.toMap(ChatMessage::getId, Function.identity(), (a, b) -> a));
        if (polls.isEmpty()) {
            return Map.of();
        }
        List<ChatPollVoteRepository.Summary> all = votes.findOfMessages(polls.keySet());
        Map<UUID, List<ChatPollVoteRepository.Summary>> byOption = all.stream()
                .collect(Collectors.groupingBy(ChatPollVoteRepository.Summary::getOptionId));
        Map<UUID, Set<UUID>> voters = new HashMap<>();
        all.forEach(vote -> voters.computeIfAbsent(vote.getMessageId(), id -> new HashSet<>()).add(vote.getUserId()));
        Map<UUID, String> photos = avatarUrls.apply(all.stream().map(ChatPollVoteRepository.Summary::getUserId)
                .distinct().toList());
        Map<UUID, List<ChatPollOption>> optionsOf = options.findOfMessages(polls.keySet()).stream()
                .collect(Collectors.groupingBy(ChatPollOption::getMessageId));
        Map<UUID, ChatDtos.Poll> result = new HashMap<>();
        polls.forEach((messageId, message) -> result.put(messageId, new ChatDtos.Poll(message.getPollMultiple(),
                voters.getOrDefault(messageId, Set.of()).size(),
                optionsOf.getOrDefault(messageId, List.of()).stream().map(option -> {
                    List<ChatPollVoteRepository.Summary> given = byOption.getOrDefault(option.getId(), List.of());
                    return new ChatDtos.PollOption(option.getId(), crypto.openText(option.getStoredLabel()),
                            given.stream().anyMatch(vote -> vote.getUserId().equals(meId)),
                            given.stream().map(vote -> new ChatDtos.Person(vote.getUserId(), vote.getUserName(),
                                    photos.get(vote.getUserId()))).toList());
                }).toList())));
        return result;
    }

    /** Sprawy z wiadomości od aplikacji, z tym, kto i kiedy je załatwił. */
    public Map<UUID, ChatDtos.Notice> notices(List<ChatMessage> messages) {
        Map<UUID, ChatMessage> bySystem = messages.stream()
                .filter(message -> message.getAuthor() == null
                        && message.getConversation().getKind() == ChatKind.SYSTEM)
                .collect(Collectors.toMap(ChatMessage::getId, Function.identity(), (a, b) -> a));
        if (bySystem.isEmpty()) {
            return Map.of();
        }
        List<ChatNoticeMessageRepository.Item> all = notices.findItems(bySystem.keySet());
        Map<UUID, ChatNotice> known = notices.findNotices(all.stream()
                        .map(ChatNoticeMessageRepository.Item::getNoticeId).distinct().toList()).stream()
                .collect(Collectors.toMap(ChatNotice::getId, Function.identity()));
        Map<UUID, NoticeRetries.State> states = retries.states(known.values().stream()
                .filter(notice -> notice.getResolvedAt() == null).toList());
        Map<UUID, List<ChatNoticeMessageRepository.Item>> itemsOf = all.stream()
                .collect(Collectors.groupingBy(ChatNoticeMessageRepository.Item::getMessageId));
        Map<UUID, ChatDtos.Notice> result = new HashMap<>();
        for (ChatNoticeMessage message : notices.findOfMessages(bySystem.keySet())) {
            List<ChatNoticeMessageRepository.Item> items = itemsOf.getOrDefault(message.getMessageId(), List.of());
            List<ChatNotice> about = items.stream().map(item -> known.get(item.getNoticeId())).toList();
            // Pierwszy wiersz treści to tytuł; reszta to te same sprawy dla telefonów bez kart.
            String title = crypto.openText(bySystem.get(message.getMessageId()).getStoredBody()).split("\n", 2)[0];
            boolean done = about.stream().allMatch(notice -> notice.getResolvedAt() != null);
            ChatNotice last = done ? about.stream().max(Comparator.comparing(ChatNotice::getResolvedAt)).orElse(null)
                    : null;
            boolean byHand = message.getKind().closedByHand();
            result.put(message.getMessageId(), new ChatDtos.Notice(message.getKind(), message.getStore().getId(),
                    message.getStore().getNumber(), title,
                    about.size() == 1 ? about.getFirst().getUrl() : message.getKind().url(),
                    message.getKind().mobileUrl(), message.getKind().computerOnly(),
                    items.stream().map(item -> item(known.get(item.getNoticeId()), item.getNote(),
                            states.get(item.getNoticeId()))).toList(),
                    last == null ? null : last.getResolvedAt(), last == null ? null : doneBy(last),
                    byHand && !done, byHand && done && about.stream().anyMatch(ChatNotice::isByHand)));
        }
        return result;
    }

    private static ChatDtos.NoticeItem item(ChatNotice notice, String note, NoticeRetries.State state) {
        String detail = state != null && state.detail() != null ? state.detail() : notice.getDetail();
        return new ChatDtos.NoticeItem(notice.getId(), notice.getLabel(), note != null ? note : detail,
                notice.getUrl(), notice.getResolvedAt(), doneBy(notice), state == null ? null : state.progress(),
                state == null ? null : state.retry());
    }

    private static String doneBy(ChatNotice notice) {
        return notice.getResolvedBy() == null ? null : notice.getResolvedBy().getDisplayName();
    }

    public List<ChatMessagePin> pins(UUID conversationId, UUID userId) {
        return pins.findVisible(conversationId, userId);
    }

    /** Układ listy konta po rozmowie (tylko rozmowy, w których coś zmieniono). */
    public Map<UUID, ChatConversationState> states(UUID userId) {
        return states.findByUserId(userId).stream()
                .collect(Collectors.toMap(ChatConversationState::getConversationId, Function.identity()));
    }

    /** Odczytanie rozmowy (albo własna wiadomość) zdejmuje „oznaczona jako nieprzeczytana”. */
    public void clearMarkedUnread(UUID userId, UUID conversationId) {
        states.clearMarkedUnread(userId, conversationId);
    }

    /** Kto z podanych ma rozmowę w archiwum: nie dostaje o niej powiadomień, jak o wyciszonej. */
    public Collection<UUID> archiving(Collection<UUID> userIds, UUID conversationId) {
        return states.findArchiving(userIds, conversationId);
    }
}
