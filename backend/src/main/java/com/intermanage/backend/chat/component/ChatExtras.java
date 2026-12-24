package com.intermanage.backend.chat.component;

import java.util.Collection;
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
import com.intermanage.backend.chat.entity.ChatMessage;
import com.intermanage.backend.chat.entity.ChatMessagePin;
import com.intermanage.backend.chat.entity.ChatPollOption;
import com.intermanage.backend.chat.entity.ChatStar;
import com.intermanage.backend.chat.repository.ChatConversationStateRepository;
import com.intermanage.backend.chat.repository.ChatMessagePinRepository;
import com.intermanage.backend.chat.repository.ChatPollOptionRepository;
import com.intermanage.backend.chat.repository.ChatPollVoteRepository;
import com.intermanage.backend.chat.repository.ChatStarRepository;

/**
 * Dodatki do wiadomości i rozmów na listach czatu: gwiazdki, ankiety z głosami, przypięte wiadomości i układ listy
 * konta (przypięte, archiwum, oznaczone jako nieprzeczytane). Same odczyty; zmiany robi {@code ChatActionsService}.
 */
@Component
public class ChatExtras {

    private final ChatStarRepository stars;
    private final ChatPollOptionRepository options;
    private final ChatPollVoteRepository votes;
    private final ChatMessagePinRepository pins;
    private final ChatConversationStateRepository states;
    private final ChatCrypto crypto;

    public ChatExtras(ChatStarRepository stars, ChatPollOptionRepository options, ChatPollVoteRepository votes,
            ChatMessagePinRepository pins, ChatConversationStateRepository states, ChatCrypto crypto) {
        this.stars = stars;
        this.options = options;
        this.votes = votes;
        this.pins = pins;
        this.states = states;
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
