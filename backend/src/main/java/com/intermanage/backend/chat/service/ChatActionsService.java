package com.intermanage.backend.chat.service;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.chat.component.ChatCrypto;
import com.intermanage.backend.chat.dto.ChatDtos;
import com.intermanage.backend.chat.entity.ChatConversation;
import com.intermanage.backend.chat.entity.ChatConversationState;
import com.intermanage.backend.chat.entity.ChatKind;
import com.intermanage.backend.chat.entity.ChatMember;
import com.intermanage.backend.chat.entity.ChatMention;
import com.intermanage.backend.chat.entity.ChatMessage;
import com.intermanage.backend.chat.entity.ChatMessageEdit;
import com.intermanage.backend.chat.entity.ChatMessageHide;
import com.intermanage.backend.chat.entity.ChatMessagePin;
import com.intermanage.backend.chat.entity.ChatPollOption;
import com.intermanage.backend.chat.entity.ChatPollVote;
import com.intermanage.backend.chat.entity.ChatStar;
import com.intermanage.backend.chat.repository.ChatAttachmentRepository;
import com.intermanage.backend.chat.repository.ChatConversationRepository;
import com.intermanage.backend.chat.repository.ChatConversationStateRepository;
import com.intermanage.backend.chat.repository.ChatMemberRepository;
import com.intermanage.backend.chat.repository.ChatMentionRepository;
import com.intermanage.backend.chat.repository.ChatMessageEditRepository;
import com.intermanage.backend.chat.repository.ChatMessageHideRepository;
import com.intermanage.backend.chat.repository.ChatMessagePinRepository;
import com.intermanage.backend.chat.repository.ChatMessageRepository;
import com.intermanage.backend.chat.repository.ChatPollOptionRepository;
import com.intermanage.backend.chat.repository.ChatPollVoteRepository;
import com.intermanage.backend.chat.repository.ChatStarRepository;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.exception.ApiException;

/**
 * Działania na wiadomościach i rozmowach jak w WhatsAppie: zmiana treści, przekazanie dalej, gwiazdki, „usuń u mnie”,
 * przypięcie, ankiety, układ listy rozmów, wyjście z grupy. Dostęp do rozmowy i wysyłkę sprawdza {@link ChatService}.
 */
@Service
public class ChatActionsService {

    /** Rozmowy, do których naraz przekazujemy, i wiadomości w jednym przekazaniu. */
    public static final int MAX_FORWARD_TARGETS = 5;
    public static final int MAX_SELECTED = 50;
    public static final int MAX_PINNED_CONVERSATIONS = 3;
    public static final int MAX_PINNED_MESSAGES = 3;
    public static final int MAX_POLL_OPTIONS = 12;
    public static final int MAX_POLL_OPTION = 100;
    /** Ile po wyjściu z grupy można do niej samemu wrócić („Przywróć”); później dodaje zarządzający. */
    public static final Duration REJOIN_TIME = Duration.ofHours(24);

    private static final Set<Integer> PIN_HOURS = Set.of(24, 7 * 24, 30 * 24);
    private static final int STARRED_LIMIT = 200;

    private final ChatService chat;
    private final ChatConversationRepository conversations;
    private final ChatMemberRepository members;
    private final ChatMessageRepository messages;
    private final ChatAttachmentRepository attachments;
    private final ChatMentionRepository mentions;
    private final ChatMessageEditRepository edits;
    private final ChatStarRepository stars;
    private final ChatMessageHideRepository hides;
    private final ChatMessagePinRepository pins;
    private final ChatPollOptionRepository pollOptions;
    private final ChatPollVoteRepository pollVotes;
    private final ChatConversationStateRepository states;
    private final ChatCrypto crypto;
    private final LiveEvents live;

    public ChatActionsService(ChatService chat, ChatConversationRepository conversations, ChatMemberRepository members,
            ChatMessageRepository messages, ChatAttachmentRepository attachments, ChatMentionRepository mentions,
            ChatMessageEditRepository edits, ChatStarRepository stars, ChatMessageHideRepository hides,
            ChatMessagePinRepository pins, ChatPollOptionRepository pollOptions, ChatPollVoteRepository pollVotes,
            ChatConversationStateRepository states, ChatCrypto crypto, LiveEvents live) {
        this.chat = chat;
        this.conversations = conversations;
        this.members = members;
        this.messages = messages;
        this.attachments = attachments;
        this.mentions = mentions;
        this.edits = edits;
        this.stars = stars;
        this.hides = hides;
        this.pins = pins;
        this.pollOptions = pollOptions;
        this.pollVotes = pollVotes;
        this.states = states;
        this.crypto = crypto;
        this.live = live;
    }

    // ---------------------------------------------------------------- treść wiadomości

    /**
     * Zmiana treści przez autora do {@link ChatService#EDIT_TIME} po wysłaniu. Poprzednia treść zostaje w bazie, inni
     * widzą „Edytowano”. Nowe oznaczenia dochodzą do dotychczasowych; nikt nie dostaje drugiego powiadomienia.
     */
    @Transactional
    public ChatDtos.Message edit(UUID userId, UUID messageId, ChatDtos.EditRequest request) {
        AppUser me = chat.user(userId);
        ChatMessage message = chat.message(me, messageId);
        ChatService.requireOrdinary(message);
        if (!ChatService.mine(message, me)) {
            throw ApiException.forbidden("Zmieniasz tylko swoje wiadomości");
        }
        if (chat.editableUntil(message, me) == null) {
            throw ApiException.conflict(message.getCreatedAt().plus(ChatService.EDIT_TIME).isAfter(Instant.now())
                    ? "Tej wiadomości nie można zmienić"
                    : "Wiadomość można zmienić do " + ChatService.EDIT_TIME.toMinutes() + " minut po wysłaniu");
        }
        String text = request.body().strip();
        if (text.length() > ChatService.MAX_BODY) {
            throw ApiException.badRequest("Wiadomość może mieć najwyżej " + ChatService.MAX_BODY + " znaków");
        }
        ChatConversation conversation = message.getConversation();
        if (!text.equals(crypto.openText(message.getStoredBody()))) {
            List<ChatMention> known = mentions.findOfMessages(List.of(messageId));
            Set<UUID> added = new LinkedHashSet<>();
            for (ChatService.Resolved mention : chat.resolveMentions(conversation, me, chat.memberUsers(conversation),
                    request.mentions())) {
                if (known.stream().noneMatch(old -> old.getKind() == mention.kind()
                        && java.util.Objects.equals(old.getTargetId(), mention.targetId()))) {
                    mentions.save(new ChatMention(message, mention.kind(), mention.targetId(), mention.label()));
                    added.addAll(mention.recipients());
                }
            }
            added.remove(userId);
            edits.save(new ChatMessageEdit(messageId, message.getStoredBody()));
            message.edit(crypto.sealText(text));
            messages.flush();
            if (!added.isEmpty()) {
                mentions.addRecipients(messageId, added);
            }
            chat.announce(conversation, chat.audience(conversation), "edited", Map.of("messageId", messageId));
        }
        return chat.toMessage(message, me);
    }

    /**
     * Przekazanie wiadomości do kilku rozmów: treść i załączniki kopiuje serwer, więc telefon ani przeglądarka nic nie
     * wysyła drugi raz. Ankieta idzie jako nowa, bez głosów. Odpowiedź przekazana dalej traci cytat (jak w WhatsAppie).
     */
    @Transactional
    public void forward(UUID userId, ChatDtos.ForwardRequest request) {
        Set<UUID> targets = new LinkedHashSet<>(request.conversationIds());
        if (targets.isEmpty() || targets.size() > MAX_FORWARD_TARGETS) {
            throw ApiException.badRequest("Wybierz od 1 do " + MAX_FORWARD_TARGETS + " rozmów");
        }
        AppUser me = chat.user(userId);
        List<ChatMessage> sources = selected(me, request.messageIds());
        Set<UUID> known = null;
        for (ChatMessage source : sources) {
            if (source.getRetractedAt() != null) {
                throw ApiException.conflict("Usuniętej wiadomości nie przekażesz dalej");
            }
            ChatService.requireOrdinary(source);
            if (source.getContactUser() != null && !source.getContactUser().getId().equals(userId)) {
                if (known == null) {
                    known = chat.candidates(me, null).stream().map(AppUser::getId).collect(Collectors.toSet());
                }
                if (!known.contains(source.getContactUser().getId())) {
                    throw ApiException.badRequest("Przekażesz tylko kontakt do osoby z Twoich sklepów");
                }
            }
        }
        Map<UUID, List<ChatPollOption>> options = pollOptions
                .findOfMessages(sources.stream().map(ChatMessage::getId).toList()).stream()
                .collect(Collectors.groupingBy(ChatPollOption::getMessageId));
        for (UUID target : targets) {
            ChatConversation conversation = chat.visible(me, target);
            chat.requirePosting(conversation, me);
            List<AppUser> people = chat.memberUsers(conversation);
            for (ChatMessage source : sources) {
                String text = crypto.openText(source.getStoredBody());
                ChatMessage copy = new ChatMessage(conversation, me, crypto.sealText(text), null)
                        .withContact(source.getContactUser()).asForwarded();
                if (source.isPoll()) {
                    copy.asPoll(source.getPollMultiple());
                }
                messages.saveAndFlush(copy);
                int files = attachments.copyTo(source.getId(), copy.getId());
                if (files == 0 && text.isEmpty() && copy.getContactUser() == null) {
                    throw ApiException.conflict("Zdjęcie albo film już wygasł, nie da się go przekazać dalej");
                }
                options.getOrDefault(source.getId(), List.of()).forEach(option -> pollOptions.save(
                        new ChatPollOption(copy.getId(), option.getPosition(), option.getStoredLabel())));
                pollOptions.flush();
                chat.deliver(copy, me, people, Set.of());
            }
        }
    }

    // ---------------------------------------------------------------- gwiazdki i „usuń u mnie”

    @Transactional
    public void star(UUID userId, ChatDtos.StarRequest request) {
        AppUser me = chat.user(userId);
        List<ChatMessage> list = selected(me, request.messageIds());
        Map<UUID, ChatStar> current = stars.findActive(userId, ids(list)).stream()
                .collect(Collectors.toMap(ChatStar::getMessageId, Function.identity()));
        for (ChatMessage message : list) {
            ChatStar star = current.get(message.getId());
            if (request.starred() && star == null) {
                ChatService.requireOrdinary(message);
                stars.save(new ChatStar(message.getId(), userId));
            } else if (!request.starred() && star != null) {
                star.remove();
            }
        }
        toMe(userId, "star", list);
    }

    /** Moje wiadomości z gwiazdką ze wszystkich rozmów, od ostatnio oznaczonej. */
    @Transactional
    public List<ChatDtos.Starred> starred(UUID userId) {
        AppUser me = chat.user(userId);
        List<UUID> visible = chat.visible(me).stream().map(ChatConversation::getId).toList();
        List<UUID> starred = visible.isEmpty() ? List.of()
                : stars.findStarred(userId, visible, Limit.of(STARRED_LIMIT));
        if (starred.isEmpty()) {
            return List.of();
        }
        List<ChatMessage> list = messages.findAllWithConversation(starred);
        Map<UUID, String> photos = chat.avatarUrls(list.stream().map(ChatMessage::getAuthor)
                .filter(java.util.Objects::nonNull).map(AppUser::getId).distinct().toList());
        Map<UUID, UUID> conversationOf = list.stream()
                .collect(Collectors.toMap(ChatMessage::getId, message -> message.getConversation().getId()));
        // Gwiazdki są tylko przy niecofniętych, więc widok moderatora (treść cofniętych) nie ma tu znaczenia.
        Map<UUID, ChatDtos.Message> byId = chat.toMessages(list, me, false, photos).stream()
                .collect(Collectors.toMap(ChatDtos.Message::id, Function.identity()));
        return starred.stream().filter(byId::containsKey)
                .map(id -> new ChatDtos.Starred(conversationOf.get(id), byId.get(id))).toList();
    }

    /** „Usuń u mnie”: wiadomości znikają z mojej rozmowy, licznika, listy i szukania; inni dalej je widzą. */
    @Transactional
    public void hide(UUID userId, List<UUID> messageIds) {
        AppUser me = chat.user(userId);
        List<ChatMessage> list = selected(me, messageIds);
        Set<UUID> already = hides.findActive(userId, ids(list)).stream().map(ChatMessageHide::getMessageId)
                .collect(Collectors.toSet());
        list.stream().map(ChatMessage::getId).filter(id -> !already.contains(id))
                .forEach(id -> hides.save(new ChatMessageHide(id, userId)));
        toMe(userId, "hidden", list);
    }

    /** „Przywróć” po „Usuń u mnie”. */
    @Transactional
    public void unhide(UUID userId, List<UUID> messageIds) {
        AppUser me = chat.user(userId);
        List<ChatMessage> list = selected(me, messageIds);
        hides.findActive(userId, ids(list)).forEach(ChatMessageHide::remove);
        toMe(userId, "hidden", list);
    }

    // ---------------------------------------------------------------- przypięcie wiadomości

    /** Przypięcie dla wszystkich; czwarta przypięta odpina najstarszą (jak w WhatsAppie). */
    @Transactional
    public void pin(UUID userId, UUID messageId, ChatDtos.PinRequest request) {
        if (!PIN_HOURS.contains(request.hours())) {
            throw ApiException.badRequest("Wiadomość przypniesz na 24 godziny, 7 dni albo 30 dni");
        }
        AppUser me = chat.user(userId);
        ChatMessage message = chat.message(me, messageId);
        ChatService.requireOrdinary(message);
        if (message.getRetractedAt() != null) {
            throw ApiException.conflict("Usuniętej wiadomości nie przypniesz");
        }
        ChatConversation conversation = message.getConversation();
        requirePinning(conversation, me);
        List<ChatMessagePin> open = pins.findOpen(conversation.getId());
        boolean again = open.stream().anyMatch(pin -> pin.getMessage().getId().equals(messageId) && !pin.expired());
        // Wygasłe i wcześniejsze przypięcie tej samej wiadomości zamykamy, a przy komplecie także najstarsze.
        List<ChatMessagePin> kept = new ArrayList<>();
        for (ChatMessagePin pin : open) {
            if (pin.expired() || pin.getMessage().getId().equals(messageId)
                    || pin.getMessage().getRetractedAt() != null) {
                pin.unpin(me);
            } else {
                kept.add(pin);
            }
        }
        kept.stream().limit(Math.max(0, kept.size() - MAX_PINNED_MESSAGES + 1)).forEach(pin -> pin.unpin(me));
        pins.flush();
        pins.saveAndFlush(new ChatMessagePin(message, me, Duration.ofHours(request.hours())));
        if (!again) {
            chat.systemMessage(conversation, me, "przypina wiadomość");
        }
        chat.announce(conversation, chat.audience(conversation), "pinned", Map.of("messageId", messageId));
    }

    @Transactional
    public void unpin(UUID userId, UUID messageId) {
        AppUser me = chat.user(userId);
        ChatMessage message = chat.message(me, messageId);
        ChatConversation conversation = message.getConversation();
        requirePinning(conversation, me);
        pins.findOpenOf(messageId).ifPresent(pin -> pin.unpin(me));
        chat.announce(conversation, chat.audience(conversation), "pinned", Map.of("messageId", messageId));
    }

    private void requirePinning(ChatConversation conversation, AppUser me) {
        if (!chat.canPin(conversation, me)) {
            throw ApiException.forbidden("W tej rozmowie wiadomości przypina zarządzający czatem");
        }
    }

    // ---------------------------------------------------------------- ankiety

    @Transactional
    public ChatDtos.Message createPoll(UUID userId, UUID conversationId, ChatDtos.PollRequest request) {
        AppUser me = chat.user(userId);
        ChatConversation conversation = chat.visible(me, conversationId);
        var already = chat.alreadySent(me, conversation, request.clientId());
        if (already.isPresent()) {
            return already.get();
        }
        chat.requirePosting(conversation, me);
        List<String> labels = request.options().stream().map(option -> option == null ? "" : option.strip())
                .filter(option -> !option.isEmpty()).toList();
        if (labels.size() < 2 || labels.size() > MAX_POLL_OPTIONS) {
            throw ApiException.badRequest("Ankieta ma od 2 do " + MAX_POLL_OPTIONS + " odpowiedzi");
        }
        if (labels.stream().map(String::toLowerCase).distinct().count() < labels.size()) {
            throw ApiException.badRequest("Odpowiedzi ankiety nie mogą się powtarzać");
        }
        if (labels.stream().anyMatch(label -> label.length() > MAX_POLL_OPTION)) {
            throw ApiException.badRequest("Odpowiedź ankiety może mieć najwyżej " + MAX_POLL_OPTION + " znaków");
        }
        ChatMessage message = messages.saveAndFlush(new ChatMessage(conversation, me,
                crypto.sealText(request.question().strip()), null)
                .withClientId(request.clientId()).asPoll(request.multiple()));
        for (int position = 0; position < labels.size(); position++) {
            pollOptions.save(new ChatPollOption(message.getId(), position, crypto.sealText(labels.get(position))));
        }
        pollOptions.flush();
        return chat.deliver(message, me, chat.memberUsers(conversation), Set.of());
    }

    /** Moje odpowiedzi zastępują poprzednie; pusta lista zdejmuje głos. */
    @Transactional
    public ChatDtos.Message vote(UUID userId, UUID messageId, ChatDtos.VoteRequest request) {
        AppUser me = chat.user(userId);
        ChatMessage message = chat.message(me, messageId);
        if (!message.isPoll()) {
            throw ApiException.badRequest("To nie jest ankieta");
        }
        if (message.getRetractedAt() != null) {
            throw ApiException.conflict("Ankieta została usunięta");
        }
        Set<UUID> wanted = new LinkedHashSet<>(request.optionIds());
        Set<UUID> allowed = pollOptions.findOfMessages(List.of(messageId)).stream().map(ChatPollOption::getId)
                .collect(Collectors.toSet());
        if (!allowed.containsAll(wanted)) {
            throw ApiException.badRequest("Nie ma takiej odpowiedzi w tej ankiecie");
        }
        if (!message.getPollMultiple() && wanted.size() > 1) {
            throw ApiException.badRequest("W tej ankiecie wybierasz jedną odpowiedź");
        }
        Map<UUID, ChatPollVote> current = new HashMap<>();
        pollVotes.findActive(messageId, userId).forEach(vote -> current.put(vote.getOptionId(), vote));
        current.forEach((option, vote) -> {
            if (!wanted.contains(option)) {
                vote.remove();
            }
        });
        pollVotes.flush();
        wanted.stream().filter(option -> !current.containsKey(option))
                .forEach(option -> pollVotes.save(new ChatPollVote(messageId, option, userId)));
        pollVotes.flush();
        ChatConversation conversation = message.getConversation();
        chat.announce(conversation, chat.audience(conversation), "poll", Map.of("messageId", messageId));
        return chat.toMessage(message, me);
    }

    // ---------------------------------------------------------------- układ listy rozmów

    /** Przypięcie na górze listy, archiwum i „oznacz jako nieprzeczytaną”; zmienia tylko podane pola. */
    @Transactional
    public ChatDtos.Conversation changeState(UUID userId, UUID conversationId, ChatDtos.StateRequest request,
            UUID currentStoreId) {
        AppUser me = chat.user(userId);
        ChatConversation conversation = chat.visible(me, conversationId);
        ChatConversationState state = states.findByUserIdAndConversationId(userId, conversationId)
                .orElseGet(() -> new ChatConversationState(userId, conversationId));
        if (Boolean.TRUE.equals(request.pinned()) && state.getPinnedAt() == null) {
            Set<UUID> visible = chat.visible(me).stream().map(ChatConversation::getId).collect(Collectors.toSet());
            long pinned = states.findByUserId(userId).stream().filter(other -> other.getPinnedAt() != null
                    && visible.contains(other.getConversationId())).count();
            if (pinned >= MAX_PINNED_CONVERSATIONS) {
                throw ApiException.conflict("Przypiąć można najwyżej " + MAX_PINNED_CONVERSATIONS + " rozmowy");
            }
        }
        if (request.pinned() != null) {
            state.pin(request.pinned());
        }
        if (request.archived() != null) {
            state.archive(request.archived());
        }
        if (request.markedUnread() != null) {
            state.markUnread(request.markedUnread());
        }
        states.saveAndFlush(state);
        live.publishToUsers(List.of(userId), "chat", Map.of("type", "state", "conversationId", conversationId));
        return chat.summaries(List.of(conversation), me, currentStoreId).getFirst();
    }

    // ---------------------------------------------------------------- grupa

    /** Kto może pisać: wszyscy albo tylko zarządzający czatem. */
    @Transactional
    public ChatDtos.Conversation restrictPosting(UUID userId, UUID conversationId, boolean adminsOnly) {
        AppUser me = chat.user(userId);
        ChatConversation conversation = chat.editable(me, conversationId);
        if (conversation.isAdminsOnlyPost() != adminsOnly) {
            conversation.restrictPosting(adminsOnly);
            chat.systemMessage(conversation, me, adminsOnly ? "ustawia: piszą tylko zarządzający czatem"
                    : "pozwala pisać wszystkim");
            chat.announce(conversation, chat.audience(conversation), "conversation", Map.of());
        }
        return chat.summaries(List.of(conversation), me, ChatService.storeId(conversation)).getFirst();
    }

    @Transactional
    public void leave(UUID userId, UUID conversationId) {
        AppUser me = chat.user(userId);
        ChatConversation conversation = chat.visible(me, conversationId);
        if (conversation.getKind() != ChatKind.GROUP) {
            throw ApiException.badRequest("Opuścić można tylko grupę");
        }
        Set<UUID> told = chat.audience(conversation);
        members.findActive(List.of(conversationId)).stream()
                .filter(member -> member.getUser().getId().equals(userId)).forEach(member -> member.remove(me));
        members.flush();
        chat.systemMessage(conversation, me, "opuszcza grupę");
        chat.announce(conversation, told, "conversation", Map.of());
    }

    /** „Przywróć” po opuszczeniu grupy: tylko kto sam z niej wyszedł i nie dawniej niż {@link #REJOIN_TIME}. */
    @Transactional
    public ChatDtos.Conversation rejoin(UUID userId, UUID conversationId) {
        AppUser me = chat.user(userId);
        ChatConversation conversation = conversations.findWithStore(conversationId)
                .filter(found -> found.getDeletedAt() == null && found.getKind() == ChatKind.GROUP)
                .filter(found -> found.getStore() == null || chat.hasStore(me, found.getStore()))
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej grupy"));
        if (!members.isMember(conversationId, userId)) {
            ChatMember last = members.findHistory(conversationId, userId).stream().findFirst()
                    .orElseThrow(() -> ApiException.notFound("Nie ma takiej grupy"));
            if (!last.leftOnOwn() || last.getRemovedAt().plus(REJOIN_TIME).isBefore(Instant.now())) {
                throw ApiException.forbidden("Do tej grupy doda Cię zarządzający czatem");
            }
            members.saveAndFlush(new ChatMember(conversation, me, me));
            chat.systemMessage(conversation, me, "wraca do grupy");
            conversations.markRead(conversationId, userId, Instant.now());
            chat.announce(conversation, chat.audience(conversation), "conversation", Map.of());
        }
        return chat.summaries(List.of(conversation), me, ChatService.storeId(conversation)).getFirst();
    }

    // ---------------------------------------------------------------- wspólne

    /** Zaznaczone wiadomości w kolejności wysłania, każda z rozmowy, którą widzę. */
    private List<ChatMessage> selected(AppUser me, List<UUID> messageIds) {
        Set<UUID> wanted = new LinkedHashSet<>(messageIds);
        if (wanted.isEmpty() || wanted.size() > MAX_SELECTED) {
            throw ApiException.badRequest("Zaznacz od 1 do " + MAX_SELECTED + " wiadomości");
        }
        List<ChatMessage> list = messages.findAllWithConversation(wanted);
        if (list.size() < wanted.size()) {
            throw ApiException.notFound("Nie ma takiej wiadomości");
        }
        list.stream().map(message -> message.getConversation().getId()).distinct()
                .forEach(id -> chat.visible(me, id));
        return list;
    }

    private static List<UUID> ids(Collection<ChatMessage> list) {
        return list.stream().map(ChatMessage::getId).toList();
    }

    /** Zmiana widoczna tylko u mnie: moje pozostałe karty i telefon odświeżają te rozmowy. */
    private void toMe(UUID userId, String type, List<ChatMessage> list) {
        list.stream().map(message -> message.getConversation().getId()).distinct().forEach(id ->
                live.publishToUsers(List.of(userId), "chat", Map.of("type", type, "conversationId", id)));
    }
}
