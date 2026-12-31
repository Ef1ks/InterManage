package com.intermanage.backend.chat.service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.component.UserImages;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionLevel;
import com.intermanage.backend.auth.entity.StoreRole;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.auth.repository.UserAvatarRepository;
import com.intermanage.backend.chat.component.ChatCrypto;
import com.intermanage.backend.chat.component.ChatExtras;
import com.intermanage.backend.push.service.PushService;
import com.intermanage.backend.chat.component.ChatTyping;
import com.intermanage.backend.chat.dto.ChatDtos;
import com.intermanage.backend.chat.entity.ChatAttachment;
import com.intermanage.backend.chat.entity.ChatAttachmentKind;
import com.intermanage.backend.chat.entity.ChatConversation;
import com.intermanage.backend.chat.entity.ChatConversationState;
import com.intermanage.backend.chat.entity.ChatKind;
import com.intermanage.backend.chat.entity.ChatLogo;
import com.intermanage.backend.chat.entity.ChatMember;
import com.intermanage.backend.chat.entity.ChatMention;
import com.intermanage.backend.chat.entity.ChatMentionKind;
import com.intermanage.backend.chat.entity.ChatMessage;
import com.intermanage.backend.chat.entity.ChatMessagePin;
import com.intermanage.backend.chat.entity.ChatMute;
import com.intermanage.backend.chat.entity.ChatReaction;
import com.intermanage.backend.chat.entity.ChatTheme;
import com.intermanage.backend.chat.entity.ChatProfile;
import com.intermanage.backend.chat.entity.ChatUserSettings;
import com.intermanage.backend.chat.mapper.ChatMapper;
import com.intermanage.backend.chat.repository.ChatAttachmentRepository;
import com.intermanage.backend.chat.repository.ChatConversationRepository;
import com.intermanage.backend.chat.repository.ChatMemberRepository;
import com.intermanage.backend.chat.repository.ChatLogoRepository;
import com.intermanage.backend.chat.repository.ChatMentionRepository;
import com.intermanage.backend.chat.repository.ChatMessageRepository;
import com.intermanage.backend.chat.repository.ChatMuteRepository;
import com.intermanage.backend.chat.repository.ChatReactionRepository;
import com.intermanage.backend.chat.repository.ChatThemeRepository;
import com.intermanage.backend.chat.repository.ChatProfileRepository;
import com.intermanage.backend.chat.repository.ChatSoundFileRepository;
import com.intermanage.backend.chat.repository.ChatUserSettingsRepository;
import com.intermanage.backend.common.component.ImageSize;
import com.intermanage.backend.common.component.LiveEvents;
import com.intermanage.backend.common.component.ObjectStorage;
import com.intermanage.backend.common.component.PrivateObjectStorage;
import com.intermanage.backend.common.component.ScanFiles;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.staff.entity.StaffDepartment;
import com.intermanage.backend.staff.entity.StaffEmployee;
import com.intermanage.backend.staff.repository.StaffEmployeeRepository;
import com.intermanage.backend.staff.service.StaffTimeService;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Czat firmowy. Każdy sklep ma czat całego sklepu (członkami są wszyscy z dostępem do sklepu), do tego grupy w sklepie
 * albo niezależne od sklepu i rozmowy dwóch osób. Pisze każdy, kto widzi rozmowę; grupy zakłada i ich członków zmienia
 * zarządzający czatem ({@code CHAT:EDIT}: domyślnie Aderon, Dyrektor, Kierownik i jego zastępca, w sklepie grupy;
 * przy grupie niezależnej także jej założyciel), on też widzi treść cofniętych wiadomości.
 *
 * <p>Wiadomość cofa się tylko dla wszystkich (znacznik): inni widzą „Wiadomość cofnięta”, moderator treść na szaro.
 * Zmiany idą na żywo do członków ({@link LiveEvents#publishToUsers}, temat {@code chat}).
 */
@Service
public class ChatService {

    public static final int PAGE_SIZE = 50;
    public static final int MAX_BODY = 4000;
    public static final int MAX_FILES = 10;
    /** Oznaczeń w jednej wiadomości (osoby, działy, wszyscy). */
    public static final int MAX_MENTIONS = 50;
    /** Logo czatu: mały obrazek, przeglądarka i tak go zmniejsza. */
    public static final long MAX_LOGO_BYTES = 2L * 1024 * 1024;
    /**
     * Pliki jednej wiadomości razem. Idą jednym żądaniem, a łącze sklepu ma ok. 200 kB/s: 10 MB to ok. 50 s, poniżej
     * 100 s, po których Cloudflare zrywa żądanie.
     */
    public static final long MAX_FILE_BYTES = 10L * 1024 * 1024;
    /** Konto jest „online”, gdy zgłosiło się w tym czasie (przeglądarka co 2 minuty, telefon co minutę). */
    public static final Duration ONLINE = Duration.ofMinutes(3);
    /**
     * Zdjęcia z czatu są do obejrzenia tydzień (potem „Zdjęcie wygasło”); plik w R2 usuwa reguła cyklu życia bucketu
     * po 8 dniach, z dniem zapasu.
     */
    public static final Duration IMAGE_TTL = Duration.ofDays(7);
    /** Ile musi być ważny adres zdjęcia, który dostaje przeglądarka (i ile może trzymać przekierowanie). */
    public static final Duration IMAGE_URL_VALIDITY = Duration.ofMinutes(20);
    /** Ile po wysłaniu autor może zmienić treść (jak w WhatsAppie). */
    public static final Duration EDIT_TIME = Duration.ofMinutes(15);
    /** Najdłuższa wiadomość głosowa. */
    public static final Duration MAX_VOICE = Duration.ofMinutes(10);

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private static final Instant FAR_FUTURE = Instant.parse("9999-12-31T00:00:00Z");
    private static final int PREVIEW = 140;
    private static final int MAX_MUTE_HOURS = 24 * 366;

    private final ChatConversationRepository conversations;
    private final ChatMemberRepository members;
    private final ChatMessageRepository messages;
    private final ChatAttachmentRepository attachments;
    private final AppUserRepository users;
    private final StoreRepository stores;
    private final UserAvatarRepository avatars;
    private final UserImages images;
    private final StaffTimeService staffTime;
    private final ChatTyping typing;
    private final LiveEvents live;
    private final ChatMapper mapper;
    private final ChatMentionRepository mentions;
    private final StaffEmployeeRepository employees;
    private final ChatLogoRepository logos;
    private final ChatMuteRepository mutes;
    private final ChatUserSettingsRepository chatSettings;
    private final ChatProfileRepository profiles;
    private final ChatCrypto crypto;
    private final PrivateObjectStorage privateStorage;
    private final PushService push;
    private final ChatThemeRepository themes;
    private final ChatReactionRepository reactions;
    private final ChatSoundFileRepository soundFiles;
    private final ChatExtras extras;

    public ChatService(ChatConversationRepository conversations, ChatMemberRepository members,
            ChatMessageRepository messages, ChatAttachmentRepository attachments, AppUserRepository users,
            StoreRepository stores, UserAvatarRepository avatars, UserImages images, StaffTimeService staffTime,
            ChatTyping typing, LiveEvents live, ChatMapper mapper, ChatMentionRepository mentions,
            StaffEmployeeRepository employees, ChatLogoRepository logos, ChatMuteRepository mutes,
            ChatUserSettingsRepository chatSettings, ChatProfileRepository profiles, ChatCrypto crypto,
            PrivateObjectStorage privateStorage, PushService push, ChatThemeRepository themes,
            ChatReactionRepository reactions, ChatSoundFileRepository soundFiles, ChatExtras extras) {
        this.conversations = conversations;
        this.members = members;
        this.messages = messages;
        this.attachments = attachments;
        this.users = users;
        this.stores = stores;
        this.avatars = avatars;
        this.images = images;
        this.staffTime = staffTime;
        this.typing = typing;
        this.live = live;
        this.mapper = mapper;
        this.mentions = mentions;
        this.employees = employees;
        this.logos = logos;
        this.mutes = mutes;
        this.chatSettings = chatSettings;
        this.profiles = profiles;
        this.crypto = crypto;
        this.privateStorage = privateStorage;
        this.push = push;
        this.themes = themes;
        this.reactions = reactions;
        this.soundFiles = soundFiles;
        this.extras = extras;
    }

    /** Plik do wysłania: treść albo ({@code redirectUrl}) krótko ważny adres w prywatnym R2. */
    public record StoredFile(String fileName, String contentType, byte[] content, String redirectUrl) {
        public StoredFile(String fileName, String contentType, byte[] content) {
            this(fileName, contentType, content, null);
        }
    }

    /** Nagranie z czatu: długość i kształt fali (liczby 0-100 po przecinku) z urządzenia nadawcy. */
    public record Voice(Integer durationMs, String waveform) {
    }

    // ---------------------------------------------------------------- rozmowy

    /** Wszystkie rozmowy konta od najświeższej; {@code currentStoreId} mówi, które należą do bieżącego sklepu. */
    @Transactional
    public List<ChatDtos.Conversation> conversations(UUID userId, UUID currentStoreId) {
        AppUser me = user(userId);
        return summaries(visible(me), me, currentStoreId);
    }

    @Transactional
    public ChatDtos.Unread unread(UUID userId) {
        AppUser me = user(userId);
        // Wyciszona rozmowa nie liczy się do licznika (jak w WhatsAppie); na liście rozmów dalej ma swój.
        Set<UUID> muted = mutedTargets(userId, ChatMute.Kind.CONVERSATION);
        Map<UUID, ChatConversationState> states = extras.states(userId);
        // Rozmowa z archiwum też nie liczy się do licznika.
        List<UUID> ids = visible(me).stream().map(ChatConversation::getId)
                .filter(id -> !muted.contains(id) && !archived(states.get(id))).toList();
        if (ids.isEmpty()) {
            return new ChatDtos.Unread(0);
        }
        Map<UUID, Long> unread = conversations.countUnread(ids, userId).stream().collect(Collectors.toMap(
                ChatConversationRepository.Unread::getConversationId, ChatConversationRepository.Unread::getUnread));
        // Rozmowa oznaczona jako nieprzeczytana, bez nowych wiadomości, liczy się jak jedna.
        long marked = ids.stream().filter(id -> !unread.containsKey(id) && states.get(id) != null
                && states.get(id).isMarkedUnread()).count();
        return new ChatDtos.Unread(unread.values().stream().mapToLong(Long::longValue).sum() + marked);
    }

    @Transactional
    public ChatDtos.Conversation createGroup(UUID userId, ChatDtos.GroupRequest request) {
        AppUser me = user(userId);
        Store store = request.storeId() == null ? null
                : myStores(me).stream().filter(s -> s.getId().equals(request.storeId())).findFirst()
                    .orElseThrow(() -> ApiException.forbidden("Nie masz dostępu do tego sklepu"));
        if (store != null && !chatEdit(me, store.getId())) {
            throw ApiException.forbidden("Grupy w sklepie zakłada osoba z uprawnieniem do zarządzania czatem");
        }
        if (store == null && !anyChatEdit(me)) {
            throw ApiException.forbidden("Grupy zakłada osoba z uprawnieniem do zarządzania czatem");
        }
        Set<UUID> wanted = new LinkedHashSet<>();
        wanted.add(userId);
        if (request.memberIds() != null) {
            wanted.addAll(request.memberIds());
        }
        Map<UUID, AppUser> allowed = byId(candidates(me, store));
        allowed.put(userId, me);
        List<AppUser> chosen = wanted.stream().map(id -> {
            AppUser user = allowed.get(id);
            if (user == null) {
                throw ApiException.badRequest(store == null ? "Do grupy dodasz tylko osoby z Twoich sklepów"
                        : "Do grupy sklepu dodasz tylko osoby z dostępem do tego sklepu");
            }
            return user;
        }).toList();
        ChatConversation conversation = conversations.save(ChatConversation.group(store, request.name().strip(), me));
        chosen.forEach(user -> members.save(new ChatMember(conversation, user, me)));
        chosen.forEach(user -> conversations.markRead(conversation.getId(), user.getId(), Instant.now()));
        systemMessage(conversation, me, "zakłada grupę „" + conversation.getName() + "”");
        announce(conversation, ids(chosen), "conversation", Map.of());
        return summaries(List.of(conversation), me, request.storeId()).getFirst();
    }

    @Transactional
    public ChatDtos.Conversation rename(UUID userId, UUID conversationId, ChatDtos.RenameRequest request) {
        AppUser me = user(userId);
        ChatConversation conversation = editable(me, conversationId);
        String name = request.name().strip();
        if (!name.equals(conversation.getName())) {
            conversation.rename(name);
            systemMessage(conversation, me, "zmienia nazwę na „" + name + "”");
        }
        announce(conversation, audience(conversation), "conversation", Map.of());
        return summaries(List.of(conversation), me, storeId(conversation)).getFirst();
    }

    /** Opis grupy albo czatu sklepu (pusty usuwa); zmienia go ten, kto zmienia nazwę i logo. */
    @Transactional
    public ChatDtos.Info describe(UUID userId, UUID conversationId, ChatDtos.DescriptionRequest request) {
        AppUser me = user(userId);
        ChatConversation conversation = editable(me, conversationId);
        String description = blankToNull(request.description());
        if (!Objects.equals(description, conversation.getDescription())) {
            conversation.describe(description);
            systemMessage(conversation, me, description == null ? "usuwa opis" : "zmienia opis");
        }
        announce(conversation, audience(conversation), "conversation", Map.of());
        return info(userId, conversationId, storeId(conversation));
    }

    // ---------------------------------------------------------------- panel informacji

    /** Najwięcej zdjęć w podglądzie panelu i plików na liście multimediów. */
    private static final int RECENT_MEDIA = 8;
    private static final int MEDIA_LIMIT = 300;
    /** Szukanie przegląda tyle ostatnich wiadomości rozmowy (treść odszyfrowuje serwer). */
    private static final int SEARCH_DEPTH = 5000;
    private static final int GLOBAL_SEARCH_DEPTH = 10_000;
    private static final int SEARCH_HITS = 50;

    // Bez readOnly: lista rozmów (wspólne grupy) zakłada brakujące czaty sklepów i stany odczytu.
    @Transactional
    public ChatDtos.Info info(UUID userId, UUID conversationId, UUID currentStoreId) {
        AppUser me = user(userId);
        ChatConversation conversation = visible(me, conversationId);
        ChatDtos.Conversation summary = summaries(List.of(conversation), me, currentStoreId).getFirst();
        Instant now = Instant.now();
        ChatDtos.MediaSummary media = new ChatDtos.MediaSummary(
                attachments.countMedia(conversationId, userId, ChatAttachmentKind.IMAGE, now),
                attachments.countMedia(conversationId, userId, ChatAttachmentKind.FILE, now)
                        + attachments.countMedia(conversationId, userId, ChatAttachmentKind.VIDEO, now),
                attachments.findMedia(conversationId, userId, now, Limit.of(RECENT_MEDIA * 4)).stream()
                        .filter(item -> item.getKind() == ChatAttachmentKind.IMAGE).limit(RECENT_MEDIA)
                        .map(this::mediaItem).toList());
        if (conversation.getKind() == ChatKind.DIRECT) {
            UUID peerId = summary.peer() == null ? null : summary.peer().id();
            ChatDtos.Profile peer = peerId == null ? null : profileOrNull(userId, peerId, currentStoreId);
            Optional<ChatMute> mute = peerId == null ? Optional.empty() : mute(userId, ChatMute.Kind.USER, peerId);
            return new ChatDtos.Info(summary, null, List.of(), media, peer,
                    peerId == null || conversation.isSelf() ? List.of() : commonGroups(me, peerId, currentStoreId),
                    mute.isPresent(), theme(userId, conversationId), mute.map(ChatMute::getMutedUntil).orElse(null));
        }
        List<AppUser> people = memberUsers(conversation);
        Map<UUID, String> photos = avatarUrls(ids(people));
        Map<UUID, Instant> seen = conversations.findSeen(ids(people)).stream().collect(Collectors.toMap(
                ChatConversationRepository.Seen::getUserId, ChatConversationRepository.Seen::getLastSeenAt));
        UUID rankStore = conversation.getStore() != null ? conversation.getStore().getId() : currentStoreId;
        Instant online = now.minus(ONLINE);
        List<ChatDtos.Member> memberList = people.stream()
                .map(user -> new ChatDtos.Member(user.getId(), user.getDisplayName(), photos.get(user.getId()),
                        rankStore == null ? null : user.rankNameIn(rankStore),
                        seen.get(user.getId()) != null && seen.get(user.getId()).isAfter(online),
                        user.getId().equals(userId)))
                // Ja na górze, potem jak w WhatsAppie alfabetycznie.
                .sorted(Comparator.comparing((ChatDtos.Member member) -> !member.me())
                        .thenComparing(member -> member.name().toLowerCase()))
                .toList();
        Optional<ChatMute> mute = mute(userId, ChatMute.Kind.CONVERSATION, conversationId);
        return new ChatDtos.Info(summary, conversation.getDescription(), memberList, media, null, List.of(),
                mute.isPresent(), theme(userId, conversationId), mute.map(ChatMute::getMutedUntil).orElse(null));
    }

    /** Motyw (tło) rozmowy dla konta: ten sam w przeglądarce i w telefonie. */
    @Transactional
    public ChatTheme.Kind setTheme(UUID userId, UUID conversationId, ChatTheme.Kind theme) {
        visible(user(userId), conversationId);
        themes.findByUserIdAndConversationId(userId, conversationId)
                .ifPresentOrElse(current -> current.change(theme),
                        () -> themes.save(new ChatTheme(userId, conversationId, theme)));
        return theme;
    }

    private ChatTheme.Kind theme(UUID userId, UUID conversationId) {
        return themes.findByUserIdAndConversationId(userId, conversationId).map(ChatTheme::getTheme)
                .orElse(ChatTheme.Kind.DEFAULT);
    }

    /** Zdjęcia i pliki rozmowy od najnowszych (bez cofniętych i wygasłych). */
    @Transactional(readOnly = true)
    public List<ChatDtos.MediaItem> media(UUID userId, UUID conversationId) {
        visible(user(userId), conversationId);
        // Głosówki są tylko w rozmowie, jak w WhatsAppie.
        return attachments.findMedia(conversationId, userId, Instant.now(), Limit.of(MEDIA_LIMIT)).stream()
                .filter(item -> item.getKind() != ChatAttachmentKind.AUDIO).map(this::mediaItem).toList();
    }

    /**
     * Szukanie w rozmowie: każde słowo musi być w treści (bez wielkości liter i polskich znaków). Treść jest w bazie
     * zaszyfrowana, więc serwer przegląda ostatnie {@link #SEARCH_DEPTH} wiadomości.
     */
    @Transactional(readOnly = true)
    public List<ChatDtos.SearchHit> search(UUID userId, UUID conversationId, String query) {
        visible(user(userId), conversationId);
        return find(List.of(conversationId), userId, query, SEARCH_DEPTH);
    }

    /** Szukanie we wszystkich widocznych rozmowach, w ostatnich {@link #GLOBAL_SEARCH_DEPTH} wiadomościach razem. */
    @Transactional
    public List<ChatDtos.SearchHit> searchAll(UUID userId, String query) {
        List<UUID> ids = visible(user(userId)).stream().map(ChatConversation::getId).toList();
        return ids.isEmpty() ? List.of() : find(ids, userId, query, GLOBAL_SEARCH_DEPTH);
    }

    private List<ChatDtos.SearchHit> find(List<UUID> conversationIds, UUID userId, String query, int depth) {
        List<String> words = java.util.Arrays.stream(plain(query == null ? "" : query).split("\\s+"))
                .filter(word -> !word.isBlank()).toList();
        if (words.isEmpty()) {
            return List.of();
        }
        List<ChatDtos.SearchHit> hits = new ArrayList<>();
        for (ChatMessageRepository.Searchable message : messages.findSearchable(conversationIds, userId,
                Limit.of(depth))) {
            String text = crypto.openText(message.getBody());
            if (text == null || text.isBlank()) {
                continue;
            }
            String folded = plain(text);
            if (words.stream().allMatch(folded::contains)) {
                int at = folded.indexOf(words.getFirst());
                int from = Math.max(0, at - 40);
                int to = Math.min(text.length(), at + words.getFirst().length() + 80);
                String preview = (from > 0 ? "…" : "") + text.substring(from, to).replaceAll("\\s+", " ")
                        + (to < text.length() ? "…" : "");
                hits.add(new ChatDtos.SearchHit(message.getId(), message.getAuthorId(), message.getAuthorName(),
                        preview, message.getCreatedAt(), message.getConversationId()));
                if (hits.size() >= SEARCH_HITS) {
                    break;
                }
            }
        }
        return hits;
    }

    /** Małe litery bez polskich znaków; długość zostaje ta sama, więc pozycja trafienia pasuje do tekstu. */
    private static String plain(String text) {
        StringBuilder result = new StringBuilder(text.length());
        for (char letter : text.toLowerCase().toCharArray()) {
            int index = "ąćęłńóśźż".indexOf(letter);
            result.append(index < 0 ? letter : "acelnoszz".charAt(index));
        }
        return result.toString();
    }

    private ChatDtos.MediaItem mediaItem(ChatAttachmentRepository.Media item) {
        return new ChatDtos.MediaItem(mapper.toAttachment(item), item.getMessageId(), item.getAuthorId(),
                item.getAuthorName(), item.getCreatedAt());
    }

    private ChatDtos.Profile profileOrNull(UUID userId, UUID peerId, UUID currentStoreId) {
        try {
            return profile(userId, peerId, currentStoreId);
        } catch (ApiException e) {
            // Osoba bez wspólnego sklepu (np. przeniesiona): panel bez profilu.
            return null;
        }
    }

    /** Grupy i czaty sklepów, w których jesteśmy oboje, od ostatnio aktywnych. */
    private List<ChatDtos.CommonGroup> commonGroups(AppUser me, UUID peerId, UUID currentStoreId) {
        List<ChatConversation> shared = new ArrayList<>();
        Map<UUID, List<AppUser>> peopleOf = new HashMap<>();
        for (ChatConversation conversation : visible(me)) {
            if (conversation.getKind() == ChatKind.DIRECT || conversation.getKind() == ChatKind.SYSTEM) {
                continue;
            }
            List<AppUser> people = memberUsers(conversation);
            if (people.stream().anyMatch(user -> user.getId().equals(peerId))) {
                shared.add(conversation);
                peopleOf.put(conversation.getId(), people);
            }
        }
        return summaries(shared, me, currentStoreId).stream()
                .sorted(Comparator.comparing((ChatDtos.Conversation summary) -> summary.lastMessageAt(),
                        Comparator.nullsLast(Comparator.reverseOrder())))
                .map(summary -> {
                    List<AppUser> people = peopleOf.get(summary.id());
                    List<String> names = people.stream().filter(user -> !user.getId().equals(me.getId()))
                            .map(user -> user.getDisplayName().split("\\s+")[0]).limit(8).toList();
                    return new ChatDtos.CommonGroup(summary, names, people.size());
                })
                .toList();
    }

    /** Zastępuje członków grupy: brakujący dostają znacznik usunięcia, nowi wchodzą od teraz (bez starych nowości). */
    @Transactional
    public ChatDtos.Conversation setMembers(UUID userId, UUID conversationId, ChatDtos.MembersRequest request) {
        AppUser me = user(userId);
        ChatConversation conversation = managed(me, conversationId);
        Set<UUID> wanted = new LinkedHashSet<>(request.userIds());
        if (wanted.isEmpty()) {
            throw ApiException.badRequest("Grupa musi mieć choć jednego członka");
        }
        List<ChatMember> current = members.findActive(List.of(conversationId));
        Set<UUID> before = current.stream().map(member -> member.getUser().getId())
                .collect(Collectors.toCollection(HashSet::new));
        Map<UUID, AppUser> allowed = byId(candidates(me, conversation.getStore()));
        allowed.put(userId, me);
        for (UUID id : wanted) {
            if (!before.contains(id) && !allowed.containsKey(id)) {
                throw ApiException.badRequest("Tej osoby nie dodasz do grupy: nie ma dostępu do sklepu grupy");
            }
        }
        current.stream().filter(member -> !wanted.contains(member.getUser().getId()))
                .forEach(member -> member.remove(me));
        wanted.stream().filter(id -> !before.contains(id)).forEach(id -> {
            members.save(new ChatMember(conversation, allowed.get(id), me));
            conversations.markRead(conversationId, id, Instant.now());
        });
        String added = wanted.stream().filter(id -> !before.contains(id)).map(id -> allowed.get(id).getDisplayName())
                .collect(Collectors.joining(", "));
        if (!added.isEmpty()) {
            systemMessage(conversation, me, "dodaje: " + added);
        }
        String removed = current.stream().filter(member -> !wanted.contains(member.getUser().getId()))
                .map(member -> member.getUser().getDisplayName()).collect(Collectors.joining(", "));
        if (!removed.isEmpty()) {
            systemMessage(conversation, me, "usuwa: " + removed);
        }
        Set<UUID> told = new HashSet<>(before);
        told.addAll(wanted);
        announce(conversation, told, "conversation", Map.of());
        return summaries(List.of(conversation), me, storeId(conversation)).getFirst();
    }

    /**
     * Rozmowa dwóch osób: istniejąca albo nowa. Druga osoba musi mieć dostęp do któregoś z moich sklepów. Ze sobą samym
     * też można pisać (notatki, „Ty” jak w WhatsAppie): wtedy członek jest jeden.
     */
    @Transactional
    public ChatDtos.Conversation direct(UUID userId, UUID otherId, UUID currentStoreId) {
        boolean self = userId.equals(otherId);
        AppUser me = user(userId);
        AppUser other = self ? me : reachable(me, otherId);
        if (other == null) {
            throw ApiException.badRequest("Z tą osobą nie porozmawiasz: nie pracuje w żadnym z Twoich sklepów");
        }
        String key = ChatConversation.directKey(userId, otherId);
        conversations.lockDirect("chat-direct:" + key);
        ChatConversation conversation = conversations.findDirect(key)
                .orElseGet(() -> {
                    ChatConversation created = conversations.save(ChatConversation.direct(userId, otherId, me));
                    members.save(new ChatMember(created, me, me));
                    if (!self) {
                        members.save(new ChatMember(created, other, me));
                        conversations.markRead(created.getId(), otherId, Instant.now());
                    }
                    conversations.markRead(created.getId(), userId, Instant.now());
                    return created;
                });
        return summaries(List.of(conversation), me, currentStoreId).getFirst();
    }

    /** Osoby do nowej rozmowy albo grupy: ze sklepu ({@code wholeCompany} = ze wszystkich moich sklepów), bez mnie. */
    @Transactional(readOnly = true)
    public List<ChatDtos.Person> candidates(UUID userId, UUID storeId, boolean wholeCompany) {
        AppUser me = user(userId);
        Store store = wholeCompany ? null : stores.findById(storeId).orElseThrow(() -> ApiException.notFound("Nie ma takiego sklepu"));
        List<AppUser> list = candidates(me, store).stream().filter(user -> !user.getId().equals(userId)).toList();
        Map<UUID, String> photos = avatarUrls(ids(list));
        return list.stream().map(user -> mapper.toPerson(user, photos.get(user.getId()))).toList();
    }

    // ---------------------------------------------------------------- wiadomości

    /** Porcja wiadomości przed {@code before} (bez niej najnowsze), od najstarszej w porcji. */
    @Transactional
    public ChatDtos.Thread thread(UUID userId, UUID conversationId, Instant before) {
        AppUser me = user(userId);
        ChatConversation conversation = visible(me, conversationId);
        conversations.startReading(List.of(conversationId), userId, Instant.now());
        List<ChatMessage> page = new ArrayList<>(messages.findPage(conversationId, userId,
                before == null ? FAR_FUTURE : before, Limit.of(PAGE_SIZE + 1)));
        boolean hasMore = page.size() > PAGE_SIZE;
        if (hasMore) {
            page = new ArrayList<>(page.subList(0, PAGE_SIZE));
        }
        page = page.reversed();
        boolean moderator = moderates(conversation, me);

        List<AppUser> people = memberUsers(conversation);
        Set<UUID> photoIds = new HashSet<>(ids(people));
        page.forEach(message -> {
            if (message.getAuthor() != null) {
                photoIds.add(message.getAuthor().getId());
            }
        });
        Map<UUID, String> photos = avatarUrls(photoIds);
        List<ChatDtos.Message> list = toMessages(page, me, moderator, photos);
        Map<UUID, AppUser> byId = byId(people);
        List<ChatDtos.Person> typingNow = typing.typingNow(conversationId, userId).stream().map(byId::get)
                .filter(Objects::nonNull).map(user -> mapper.toPerson(user, photos.get(user.getId()))).toList();
        List<ChatConversationRepository.Receipt> receipts = conversations.findReceipts(List.of(conversationId));
        List<ChatDtos.Read> reads = reads(receipts, userId);
        List<ChatDtos.Delivery> deliveries = receipts.stream()
                .map(receipt -> new ChatDtos.Delivery(receipt.getUserId(), receipt.getDeliveredAt())).toList();
        ChatDtos.Conversation summary = summaries(List.of(conversation), me, storeId(conversation)).getFirst();
        List<ChatDtos.Person> memberList = people.stream().map(user -> mapper.toPerson(user, photos.get(user.getId())))
                .toList();
        List<ChatDtos.MentionDepartment> departmentList = isPrivate(conversation) ? List.of()
                : departments(people).values().stream()
                .map(department -> new ChatDtos.MentionDepartment(department.id(), department.name(),
                        department.userIds().size()))
                .sorted(Comparator.comparing(department -> department.name().toLowerCase()))
                .toList();
        return new ChatDtos.Thread(summary, memberList, moderator, list, hasMore, reads, typingNow, departmentList,
                canMentionAll(conversation, me), theme(userId, conversationId), deliveries,
                pins(conversationId, userId), canPin(conversation, me));
    }

    /** Wiadomości przypięte u góry rozmowy, od ostatnio przypiętej. */
    private List<ChatDtos.Pin> pins(UUID conversationId, UUID userId) {
        List<ChatMessagePin> pins = extras.pins(conversationId, userId);
        if (pins.isEmpty()) {
            return List.of();
        }
        Map<UUID, List<ChatAttachmentRepository.Summary>> files = attachments
                .findOfMessages(pins.stream().map(pin -> pin.getMessage().getId()).toList()).stream()
                .collect(Collectors.groupingBy(ChatAttachmentRepository.Summary::getMessageId));
        return pins.stream().map(pin -> {
            ChatMessage message = pin.getMessage();
            return new ChatDtos.Pin(message.getId(),
                    message.getAuthor() == null ? null : message.getAuthor().getDisplayName(),
                    preview(message, files.getOrDefault(message.getId(), List.of())),
                    pin.getPinnedBy() == null ? null : pin.getPinnedBy().getDisplayName(), pin.getPinnedAt(),
                    pin.getExpiresAt());
        }).toList();
    }

    /** Wiadomość tekstowa, z plikami albo kontaktem, bez nagrania głosowego (moduły aplikacji i starsze miejsca). */
    @Transactional
    public ChatDtos.Message send(UUID userId, UUID conversationId, String body, List<MultipartFile> files,
            List<String> mentionTokens, UUID replyToId, UUID clientId, UUID contactId) {
        return send(userId, conversationId, body, files, mentionTokens, replyToId, clientId, contactId, null);
    }

    /**
     * {@code clientId}: identyfikator nadany przez nadawcę przed wysłaniem. Wysyłka bez sieci ponawia się sama, a
     * odpowiedź mogła zaginąć po zapisie, więc ten sam identyfikator oddaje zapisaną wiadomość, bez drugiej kopii,
     * powiadomień i pushy. {@code voice}: jedyny plik to nagranie z mikrofonu (wiadomość głosowa).
     */
    @Transactional
    public ChatDtos.Message send(UUID userId, UUID conversationId, String body, List<MultipartFile> files,
            List<String> mentionTokens, UUID replyToId, UUID clientId, UUID contactId, Voice voice) {
        AppUser me = user(userId);
        ChatConversation conversation = visible(me, conversationId);
        Optional<ChatDtos.Message> already = alreadySent(me, conversation, clientId);
        if (already.isPresent()) {
            return already.get();
        }
        requirePosting(conversation, me);
        ChatMessage replyTo = replyToId == null ? null : messages.findWithConversation(replyToId)
                .filter(found -> found.getConversation().getId().equals(conversationId) && !found.isSystem())
                .orElseThrow(() -> ApiException.badRequest("Odpowiadasz tylko na wiadomość z tej rozmowy"));
        List<AppUser> people = memberUsers(conversation);
        List<Resolved> resolved = resolveMentions(conversation, me, people, mentionTokens);
        String text = body == null ? "" : body.strip();
        List<MultipartFile> parts = files == null ? List.of() : files.stream().filter(file -> !file.isEmpty()).toList();
        // Kontakt: osoba z moich sklepów (albo ja), dalej niż sklepy karta nie wychodzi.
        AppUser contact = contactId == null ? null
                : contactId.equals(userId) ? me : byId(candidates(me, null)).get(contactId);
        if (contactId != null && contact == null) {
            throw ApiException.badRequest("Wyślesz kontakt tylko do osoby z Twoich sklepów");
        }
        if (text.isEmpty() && parts.isEmpty() && contact == null) {
            throw ApiException.badRequest("Napisz wiadomość albo dołącz plik");
        }
        if (text.length() > MAX_BODY) {
            throw ApiException.badRequest("Wiadomość może mieć najwyżej " + MAX_BODY + " znaków");
        }
        if (parts.size() > MAX_FILES) {
            throw ApiException.badRequest("Do jednej wiadomości dołączysz najwyżej " + MAX_FILES + " plików");
        }
        if (parts.stream().mapToLong(MultipartFile::getSize).sum() > MAX_FILE_BYTES) {
            throw ApiException.badRequest("Pliki jednej wiadomości mogą mieć razem najwyżej 10 MB");
        }
        if (voice != null && (parts.size() != 1 || !text.isEmpty() || contact != null)) {
            throw ApiException.badRequest("Wiadomość głosowa to samo nagranie, bez tekstu i innych plików");
        }
        ChatMessage message = messages.save(new ChatMessage(conversation, me, crypto.sealText(text), replyTo)
                .withClientId(clientId).withContact(contact));
        for (MultipartFile file : parts) {
            byte[] content;
            try {
                content = file.getBytes();
            } catch (IOException e) {
                throw ApiException.badRequest("Nie udało się odczytać pliku " + fileName(file));
            }
            if (voice != null) {
                attachments.save(voice(message, fileName(file), content, voice));
                continue;
            }
            // Zdjęcie i film rozpoznaje się po bajtach, nie po nazwie ani typie z przeglądarki.
            String detected = imageType(content);
            if (detected != null) {
                attachments.save(image(message, conversationId, fileName(file), detected, content));
                continue;
            }
            String video = videoType(content, file.getContentType(), fileName(file));
            if (video != null) {
                attachments.save(video(message, conversationId, fileName(file), video, content));
                continue;
            }
            String type = file.getContentType() == null || file.getContentType().isBlank()
                    ? "application/octet-stream" : file.getContentType();
            attachments.save(ChatAttachment.file(message, fileName(file), type, crypto.sealFile(content),
                    content.length));
        }
        Set<UUID> mentioned = new LinkedHashSet<>();
        for (Resolved mention : resolved) {
            mentions.save(new ChatMention(message, mention.kind(), mention.targetId(), mention.label()));
            mentioned.addAll(mention.recipients());
        }
        mentioned.remove(userId);
        messages.flush();
        if (!mentioned.isEmpty()) {
            mentions.addRecipients(message.getId(), mentioned);
        }
        return deliver(message, me, people, mentioned);
    }

    /** Wiadomość już zapisana z tym identyfikatorem nadawcy (ponowiona wysyłka po zerwanej odpowiedzi). */
    Optional<ChatDtos.Message> alreadySent(AppUser me, ChatConversation conversation, UUID clientId) {
        if (clientId == null) {
            return Optional.empty();
        }
        return messages.findByClientId(me.getId(), clientId).map(message -> {
            if (!message.getConversation().getId().equals(conversation.getId())) {
                throw ApiException.conflict("Ta wiadomość jest już w innej rozmowie");
            }
            return toMessage(message, me);
        });
    }

    /**
     * Zapisana (i wysłana do bazy) wiadomość idzie do członków: rozmowa na górę listy, liczniki, dostarczenie do kont
     * z otwartą aplikacją, wiadomość na żywo i push.
     */
    ChatDtos.Message deliver(ChatMessage message, AppUser me, List<AppUser> people, Set<UUID> mentioned) {
        ChatConversation conversation = message.getConversation();
        UUID conversationId = conversation.getId();
        UUID userId = me.getId();
        ChatMessage replyTo = message.getReplyTo();
        conversation.touch(message.getCreatedAt());
        Set<UUID> audience = new HashSet<>(ids(people));
        conversations.startReadingAt(conversationId, audience, message.getCreatedAt().minusMillis(1));
        conversations.markRead(conversationId, userId, message.getCreatedAt());
        extras.clearMarkedUnread(userId, conversationId);
        Set<UUID> online = live.connected(audience);
        if (!online.isEmpty()) {
            conversations.markDelivered(conversationId, online, message.getCreatedAt());
        }
        conversations.touchPresence(userId);
        typing.stopped(conversationId, userId);
        // Z treścią do powiadomienia w przeglądarce (toast, powiadomienie systemowe): idzie tylko do członków rozmowy.
        Map<String, Object> fields = new LinkedHashMap<>();
        fields.put("messageId", message.getId());
        fields.put("authorId", userId);
        fields.put("authorName", me.getDisplayName());
        fields.put("mentioned", List.copyOf(mentioned));
        String preview = preview(message, attachments.findOfMessages(List.of(message.getId())));
        fields.put("preview", preview);
        fields.put("kind", conversation.getKind().name());
        String title = notificationTitle(conversation);
        if (title != null) {
            fields.put("title", title);
        }
        if (replyTo != null && replyTo.getAuthor() != null) {
            fields.put("replyToAuthorId", replyTo.getAuthor().getId());
        }
        announce(conversation, audience, "message", fields);
        pushMessage(conversation, me, audience, mentioned,
                replyTo != null && replyTo.getAuthor() != null ? replyTo.getAuthor().getId() : null, preview);
        messages.flush();
        return toMessage(message, me);
    }

    /**
     * Informacja o zmianie w grupie w samej rozmowie („Anna Nowak dodaje: Jan Kowalski”). Nie liczy się jako
     * nieprzeczytana, nie powiadamia i nie przesuwa rozmowy na liście.
     */
    void systemMessage(ChatConversation conversation, AppUser actor, String what) {
        messages.saveAndFlush(new ChatMessage(conversation, actor,
                crypto.sealText(actor.getDisplayName() + " " + what), null).asSystem());
    }

    ChatDtos.Message toMessage(ChatMessage message, AppUser me) {
        return toMessages(List.of(message), me, moderates(message.getConversation(), me),
                avatarUrls(authorIds(message))).getFirst();
    }

    /**
     * Osoba, do której mogę napisać i której profil widzę: z moich sklepów, z karty kontaktu, którą dostałem w widocznej
     * rozmowie, albo z rozmowy dwóch osób, którą już mamy (osoba z karty odpisuje, choć nie mamy wspólnego sklepu).
     * Konto wyłączone odpada. {@code null} = nie.
     */
    private AppUser reachable(AppUser me, UUID otherId) {
        AppUser other = byId(candidates(me, null)).get(otherId);
        if (other != null) {
            return other;
        }
        List<UUID> storeIds = myStores(me).stream().map(Store::getId).toList();
        boolean shared = messages.isContactSharedWith(otherId, me.getId(),
                storeIds.isEmpty() ? List.of(new UUID(0, 0)) : storeIds);
        if (!shared && conversations.findDirect(ChatConversation.directKey(me.getId(), otherId))
                .filter(found -> found.getDeletedAt() == null)
                .filter(found -> members.isMember(found.getId(), me.getId())).isEmpty()) {
            return null;
        }
        return users.findWithRoleById(otherId).filter(AppUser::isEnabled).orElse(null);
    }

    /** Cofnięcie dla wszystkich: tylko autor (zarządzający czatem też nie cofa cudzych). */
    @Transactional
    public ChatDtos.Message retract(UUID userId, UUID messageId) {
        AppUser me = user(userId);
        ChatMessage message = message(me, messageId);
        boolean moderator = moderates(message.getConversation(), me);
        if (message.getRetractedAt() != null) {
            throw ApiException.conflict("Wiadomość jest już usunięta");
        }
        requireOrdinary(message);
        if (!mine(message, me)) {
            throw ApiException.forbidden("U wszystkich usuniesz tylko swoje wiadomości");
        }
        message.retract(me);
        announce(message.getConversation(), audience(message.getConversation()), "retracted",
                Map.of("messageId", messageId));
        return toMessages(List.of(message), me, moderator, avatarUrls(authorIds(message))).getFirst();
    }

    /**
     * Reakcja emotką na wiadomość (każdy członek rozmowy, także na swoją): ta sama emotka drugi raz zdejmuje reakcję
     * (znacznik). Na cofniętą wiadomość nie da się zareagować.
     */
    @Transactional
    public ChatDtos.Message react(UUID userId, UUID messageId, String text) {
        AppUser me = user(userId);
        ChatMessage message = message(me, messageId);
        if (message.getRetractedAt() != null) {
            throw ApiException.conflict("Na usuniętą wiadomość nie można zareagować");
        }
        requireOrdinary(message);
        String emoji = reactionEmoji(text);
        reactions.findActive(messageId, userId, emoji).ifPresentOrElse(ChatReaction::remove,
                () -> reactions.save(new ChatReaction(messageId, userId, emoji)));
        reactions.flush();
        announce(message.getConversation(), audience(message.getConversation()), "reaction",
                Map.of("messageId", messageId));
        return toMessages(List.of(message), me, moderates(message.getConversation(), me),
                avatarUrls(authorIds(message))).getFirst();
    }

    /** Sama emotka (z odcieniem skóry, łącznikami, flagą), nie tekst. */
    static String reactionEmoji(String text) {
        String emoji = text == null ? "" : text.strip();
        boolean parts = !emoji.isEmpty() && emoji.length() <= 32 && emoji.codePoints().allMatch(cp ->
                Character.isEmoji(cp) || Character.isEmojiComponent(cp) || cp == 0x200D || cp == 0xFE0F
                        || (cp >= 0xE0020 && cp <= 0xE007F));
        boolean picture = emoji.codePoints().anyMatch(cp ->
                Character.isExtendedPictographic(cp) || (cp >= 0x1F1E6 && cp <= 0x1F1FF));
        if (!parts || !picture) {
            throw ApiException.badRequest("Reakcja to jedna emotka");
        }
        return emoji;
    }

    /** Przywrócenie cofniętej: tylko autor, który sam ją cofnął. */
    @Transactional
    public ChatDtos.Message restore(UUID userId, UUID messageId) {
        AppUser me = user(userId);
        ChatMessage message = message(me, messageId);
        boolean moderator = moderates(message.getConversation(), me);
        if (message.getRetractedAt() == null) {
            throw ApiException.conflict("Wiadomość nie jest usunięta");
        }
        if (!canRestore(message, me)) {
            throw ApiException.forbidden("Przywracasz tylko swoje wiadomości");
        }
        message.restore();
        announce(message.getConversation(), audience(message.getConversation()), "restored",
                Map.of("messageId", messageId));
        return toMessages(List.of(message), me, moderator, avatarUrls(authorIds(message))).getFirst();
    }

    @Transactional
    public void markRead(UUID userId, UUID conversationId) {
        AppUser me = user(userId);
        ChatConversation conversation = visible(me, conversationId);
        conversations.markRead(conversationId, userId, Instant.now());
        extras.clearMarkedUnread(userId, conversationId);
        // Bez potwierdzeń odczytu inni nie dowiadują się o odczycie; własne karty odświeżają licznik.
        Set<UUID> told = receiptsOn(userId) ? audience(conversation) : Set.of(userId);
        announce(conversation, told, "read", Map.of("userId", userId));
    }

    // ---------------------------------------------------------------- profile

    /**
     * Profil osoby, z którą mam wspólny sklep (albo mój). Ranga z bieżącego sklepu, a gdy jej tam nie ma, z pierwszego
     * wspólnego sklepu, w którym ją ma.
     */
    @Transactional(readOnly = true)
    public ChatDtos.Profile profile(UUID userId, UUID otherId, UUID currentStoreId) {
        AppUser me = user(userId);
        AppUser other = userId.equals(otherId) ? me : reachable(me, otherId);
        if (other == null) {
            throw ApiException.notFound("Nie ma takiej osoby w Twoich sklepach");
        }
        ChatProfile own = profiles.findById(otherId).orElse(null);
        String rank = other.rankNameIn(currentStoreId);
        if (rank == null) {
            rank = myStores(me).stream().map(store -> other.rankNameIn(store.getId())).filter(Objects::nonNull)
                    .findFirst().orElse(null);
        }
        String position = employees.findActiveOfUsers(List.of(otherId)).stream()
                .map(employee -> employee.getPosition().getName()).findFirst().orElse(null);
        Instant lastSeen = conversations.findSeen(List.of(otherId)).stream()
                .map(ChatConversationRepository.Seen::getLastSeenAt).findFirst().orElse(null);
        return new ChatDtos.Profile(other.getId(), other.getDisplayName(), avatarUrls(List.of(otherId)).get(otherId),
                own == null ? null : own.getNickname(), own == null ? null : own.getAbout(),
                own == null ? null : own.getPhone(), rank, position, lastSeen,
                lastSeen != null && lastSeen.isAfter(Instant.now().minus(ONLINE)), userId.equals(otherId));
    }

    @Transactional
    public ChatDtos.Profile saveProfile(UUID userId, ChatDtos.ProfileRequest request, UUID currentStoreId) {
        String phone = blankToNull(request.phone());
        if (phone != null && (!phone.matches("[0-9+()\\-. ]+") || phone.replaceAll("\\D", "").length() < 6)) {
            throw ApiException.badRequest("Numer telefonu: same cyfry, spacje, „+” i „-”, co najmniej 6 cyfr");
        }
        ChatProfile own = profiles.findById(userId).orElseGet(() -> new ChatProfile(userId));
        own.change(blankToNull(request.nickname()), blankToNull(request.about()), phone);
        profiles.save(own);
        return profile(userId, userId, currentStoreId);
    }

    private static String blankToNull(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    // ---------------------------------------------------------------- ustawienia i wyciszenia

    @Transactional(readOnly = true)
    public ChatDtos.Settings settings(UUID userId) {
        ChatUserSettings own = chatSettings.findById(userId).orElseGet(() -> new ChatUserSettings(userId));
        List<ChatMute> active = mutes.findActive(userId);
        List<UUID> userIds = active.stream().filter(mute -> mute.getKind() == ChatMute.Kind.USER)
                .map(ChatMute::getTargetId).toList();
        Map<UUID, String> photos = avatarUrls(userIds);
        List<ChatDtos.Person> mutedUsers = users.findAllById(userIds).stream()
                .map(user -> mapper.toPerson(user, photos.get(user.getId())))
                .sorted(Comparator.comparing(person -> person.name().toLowerCase())).toList();
        List<UUID> mutedConversations = active.stream().filter(mute -> mute.getKind() == ChatMute.Kind.CONVERSATION)
                .map(ChatMute::getTargetId).toList();
        ChatDtos.CustomSound customSound = soundFiles.findActiveOf(userId)
                .map(file -> new ChatDtos.CustomSound(file.getId(), file.getName(),
                        "/api/chat/settings/sound/" + file.getId()))
                .orElse(null);
        // Własny dźwięk bez pliku (np. starsza aplikacja wybrała CUSTOM) gra domyślny.
        ChatUserSettings.Tone tone = own.getTone() == ChatUserSettings.Tone.CUSTOM && customSound == null
                ? ChatUserSettings.Tone.CHIME : own.getTone();
        List<UUID> archived = extras.states(userId).values().stream().filter(ChatService::archived)
                .map(ChatConversationState::getConversationId).toList();
        Instant nextUnmute = active.stream().map(ChatMute::getMutedUntil).filter(Objects::nonNull)
                .min(Comparator.naturalOrder()).orElse(null);
        return new ChatDtos.Settings(own.isReadReceipts(), own.getSound(), tone, customSound, mutedUsers,
                mutedConversations, archived, nextUnmute);
    }

    @Transactional
    public ChatDtos.Settings saveSettings(UUID userId, ChatDtos.SettingsRequest request) {
        ChatUserSettings own = chatSettings.findById(userId).orElseGet(() -> new ChatUserSettings(userId));
        boolean receiptsChanged = own.isReadReceipts() != request.readReceipts();
        own.change(request.readReceipts(), request.sound(), request.tone());
        chatSettings.save(own);
        if (receiptsChanged) {
            // „Wyświetlone” zmienia się w każdej rozmowie konta, więc członkowie odświeżają odczyty.
            AppUser me = user(userId);
            for (ChatConversation conversation : visible(me)) {
                announce(conversation, audience(conversation), "read", Map.of("userId", userId));
            }
        }
        return settings(userId);
    }

    /** Wyciszenie osoby: jej wiadomości nie dają powiadomień ani dźwięku (dalej są w rozmowach). */
    @Transactional
    public ChatDtos.Settings muteUser(UUID userId, UUID otherId, ChatDtos.MuteRequest request) {
        if (userId.equals(otherId)) {
            throw ApiException.badRequest("Nie wyciszysz siebie");
        }
        users.findById(otherId).orElseThrow(() -> ApiException.notFound("Nie ma takiego konta"));
        setMute(userId, ChatMute.Kind.USER, otherId, request);
        return settings(userId);
    }

    /** Wyciszenie rozmowy: bez powiadomień i poza licznikiem; oznaczenie mnie dalej powiadamia. */
    @Transactional
    public ChatDtos.Settings muteConversation(UUID userId, UUID conversationId, ChatDtos.MuteRequest request) {
        visible(user(userId), conversationId);
        setMute(userId, ChatMute.Kind.CONVERSATION, conversationId, request);
        live.publishToUsers(List.of(userId), "chat", Map.of("type", "conversation", "conversationId", conversationId));
        return settings(userId);
    }

    /** Wyciszenie na wybrany czas albo na zawsze; nowy wybór zamyka poprzedni wiersz (także ten, któremu minął czas). */
    private void setMute(UUID userId, ChatMute.Kind kind, UUID targetId, ChatDtos.MuteRequest request) {
        if (request.hours() != null && (request.hours() < 1 || request.hours() > MAX_MUTE_HOURS)) {
            throw ApiException.badRequest("Wyciszenie może trwać od godziny do roku albo na zawsze");
        }
        mutes.findOpen(userId, kind, targetId).ifPresent(ChatMute::remove);
        mutes.flush();
        if (request.muted()) {
            mutes.save(new ChatMute(userId, kind, targetId,
                    request.hours() == null ? null : Instant.now().plus(Duration.ofHours(request.hours()))));
            mutes.flush();
        }
    }

    private Optional<ChatMute> mute(UUID userId, ChatMute.Kind kind, UUID targetId) {
        return mutes.findActive(userId).stream()
                .filter(mute -> mute.getKind() == kind && mute.getTargetId().equals(targetId)).findFirst();
    }

    private static boolean archived(ChatConversationState state) {
        return state != null && state.getArchivedAt() != null;
    }

    private Set<UUID> mutedTargets(UUID userId, ChatMute.Kind kind) {
        return mutes.findActive(userId).stream().filter(mute -> mute.getKind() == kind).map(ChatMute::getTargetId)
                .collect(Collectors.toSet());
    }

    private boolean receiptsOn(UUID userId) {
        return chatSettings.findById(userId).map(ChatUserSettings::isReadReceipts).orElse(true);
    }

    /**
     * Odczyty rozmowy. Potwierdzenia działają w obie strony: konto z wyłączonymi widzi tylko własny odczyt, a odczytów
     * kont z wyłączonymi nie widzi nikt.
     */
    private List<ChatDtos.Read> reads(List<ChatConversationRepository.Receipt> all, UUID userId) {
        boolean mineOn = receiptsOn(userId);
        Set<UUID> hidden = all.isEmpty() ? Set.of()
                : new HashSet<>(chatSettings.findWithoutReceipts(all.stream()
                        .map(ChatConversationRepository.Receipt::getUserId).toList()));
        return all.stream()
                .filter(read -> read.getUserId().equals(userId) || (mineOn && !hidden.contains(read.getUserId())))
                .map(read -> new ChatDtos.Read(read.getUserId(), read.getLastReadAt())).toList();
    }

    /** Jedna linijka o wiadomości: treść bez znaczników formatowania, a bez treści rodzaj załącznika albo kontakt. */
    String preview(ChatMessage message, List<ChatAttachmentRepository.Summary> files) {
        String text = ChatFormat.plain(crypto.openText(message.getStoredBody()));
        if (message.isPoll()) {
            return shortened("Ankieta: " + text);
        }
        if (!text.isEmpty()) {
            return shortened(text);
        }
        if (files.isEmpty()) {
            return message.getContactUser() == null ? ""
                    : "Kontakt: " + message.getContactUser().getDisplayName();
        }
        ChatAttachmentRepository.Summary voice = files.getFirst();
        if (voice.getKind() == ChatAttachmentKind.AUDIO) {
            int seconds = voice.getDurationMs() == null ? 0 : Math.round(voice.getDurationMs() / 1000f);
            return "Wiadomość głosowa (%d:%02d)".formatted(seconds / 60, seconds % 60);
        }
        int images = (int) files.stream().filter(file -> file.getKind() == ChatAttachmentKind.IMAGE).count();
        int gifs = (int) files.stream().filter(file -> file.getKind() == ChatAttachmentKind.IMAGE
                && "image/gif".equals(file.getContentType())).count();
        int videos = (int) files.stream().filter(file -> file.getKind() == ChatAttachmentKind.VIDEO).count();
        return filesPreview(files.size(), images, gifs, videos);
    }

    private static String shortened(String text) {
        return text.length() > PREVIEW ? text.substring(0, PREVIEW) + "…" : text;
    }

    private static String filesPreview(int files, int images, int gifs, int videos) {
        if (videos == files) {
            return videos == 1 ? "Film" : "Filmy: " + videos;
        }
        if (gifs == files) {
            return gifs == 1 ? "GIF" : "GIF-y: " + gifs;
        }
        if (images == files) {
            return images == 1 ? "Zdjęcie" : "Zdjęcia: " + images;
        }
        return files == 1 ? "Plik" : "Pliki: " + files;
    }

    /**
     * Zdjęcie do prywatnego R2 (bucket bez publicznego dostępu; klucz z losową częścią), a bez R2 do bazy, zaszyfrowane
     * jak pliki. Gdy transakcja się wycofa, plik w R2 zostaje bez wiersza i znika z regułą cyklu życia.
     */
    private ChatAttachment image(ChatMessage message, UUID conversationId, String fileName, String type,
            byte[] content) {
        ImageSize size = ImageSize.of(content);
        String key = store(conversationId, type, content);
        return ChatAttachment.image(message, fileName, type, content.length, key,
                key == null ? crypto.sealFile(content) : null, size == null ? null : size.width(),
                size == null ? null : size.height(), Instant.now().plus(IMAGE_TTL));
    }

    /** Film: tak samo jak zdjęcie, w R2 i na tydzień. */
    private ChatAttachment video(ChatMessage message, UUID conversationId, String fileName, String type,
            byte[] content) {
        String key = store(conversationId, type, content);
        return ChatAttachment.video(message, fileName, type, content.length, key,
                key == null ? crypto.sealFile(content) : null, Instant.now().plus(IMAGE_TTL));
    }

    private ChatAttachment voice(ChatMessage message, String fileName, byte[] content, Voice voice) {
        String type = isWebm(content) ? "audio/webm" : ChatSoundService.audioType(content);
        if (type == null) {
            throw ApiException.badRequest("Nie udało się odczytać nagrania");
        }
        int duration = voice.durationMs() == null ? 0 : Math.max(0, voice.durationMs());
        if (duration > MAX_VOICE.toMillis() + 1000) {
            throw ApiException.badRequest("Wiadomość głosowa może mieć najwyżej " + MAX_VOICE.toMinutes() + " minut");
        }
        String waveform = voice.waveform() != null && voice.waveform().matches("\\d{1,3}(,\\d{1,3}){0,99}")
                ? voice.waveform() : null;
        return ChatAttachment.voice(message, fileName, type, crypto.sealFile(content), content.length, duration,
                waveform);
    }

    /** Plik w prywatnym R2 pod nowym kluczem; {@code null} = serwer nie ma R2, treść idzie do bazy. */
    private String store(UUID conversationId, String type, byte[] content) {
        if (!privateStorage.enabled()) {
            return null;
        }
        String key = "chat/" + conversationId + "/" + UUID.randomUUID() + extension(type);
        try {
            privateStorage.put(key, type, content);
        } catch (ObjectStorage.ObjectStorageException e) {
            log.warn("Nie udało się zapisać zdjęcia albo filmu czatu {} w R2", key, e);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE,
                    "Nie udało się zapisać zdjęcia na serwerze plików. Spróbuj ponownie za chwilę");
        }
        return key;
    }

    /**
     * Film, który odtworzy przeglądarka i telefon: MP4 / MOV ({@code ftyp}, bez samego dźwięku M4A) albo WEBM, gdy
     * nadawca też podał film. {@code null} = zwykły plik.
     */
    static String videoType(byte[] content, String declared, String fileName) {
        String name = fileName.toLowerCase();
        boolean claimed = declared != null && declared.startsWith("video/")
                || name.endsWith(".mp4") || name.endsWith(".mov") || name.endsWith(".m4v");
        if (!claimed) {
            return null;
        }
        if (isWebm(content)) {
            return "video/webm";
        }
        if (content.length < 12 || content[4] != 'f' || content[5] != 't' || content[6] != 'y' || content[7] != 'p') {
            return null;
        }
        return content[8] == 'M' && content[9] == '4' && content[10] == 'A' ? null : "video/mp4";
    }

    /** Kontener WEBM (EBML): głosówki i filmy z przeglądarki. */
    private static boolean isWebm(byte[] content) {
        return content.length > 4 && (content[0] & 0xFF) == 0x1A && (content[1] & 0xFF) == 0x45
                && (content[2] & 0xFF) == 0xDF && (content[3] & 0xFF) == 0xA3;
    }

    /** Zdjęcie w czacie po pierwszych bajtach: JPG, PNG, WEBP i GIF (GIF zostaje animowany); inne = {@code null}. */
    static String imageType(byte[] content) {
        if (content.length >= 6 && content[0] == 'G' && content[1] == 'I' && content[2] == 'F' && content[3] == '8'
                && (content[4] == '7' || content[4] == '9') && content[5] == 'a') {
            return "image/gif";
        }
        String detected = ScanFiles.contentType(content);
        return detected != null && detected.startsWith("image/") ? detected : null;
    }

    private static String extension(String type) {
        return switch (type) {
            case "image/gif" -> ".gif";
            case "image/jpeg" -> ".jpg";
            case "image/png" -> ".png";
            case "image/webp" -> ".webp";
            case "video/mp4" -> ".mp4";
            case "video/webm" -> ".webm";
            default -> "";
        };
    }

    /** Nazwa rozmowy w powiadomieniu; rozmowa dwóch osób jej nie ma (tytułem jest autor). */
    /**
     * Powiadomienie push do telefonów członków rozmowy (bez autora). Kto wyciszył rozmowę albo autora, nie dostaje go;
     * oznaczenie (osoba, dział, @wszyscy) i odpowiedź na moją wiadomość przychodzą zawsze. Dotknięcie otwiera rozmowę.
     */
    private void pushMessage(ChatConversation conversation, AppUser author, Set<UUID> audience, Set<UUID> mentioned,
            UUID repliedTo, String preview) {
        Set<UUID> recipients = new HashSet<>(audience);
        recipients.remove(author.getId());
        if (recipients.isEmpty()) {
            return;
        }
        Set<UUID> always = new HashSet<>(mentioned);
        if (repliedTo != null) {
            always.add(repliedTo);
        }
        always.retainAll(recipients);
        Set<UUID> regular = new HashSet<>(recipients);
        regular.removeAll(always);
        if (!regular.isEmpty()) {
            regular.removeAll(mutes.findMuting(regular, conversation.getId(), author.getId()));
        }
        if (!regular.isEmpty()) {
            regular.removeAll(extras.archiving(regular, conversation.getId()));
        }
        String place = notificationTitle(conversation);
        String title = place == null ? author.getDisplayName() : place;
        String body = place == null ? preview : author.getDisplayName() + ": " + preview;
        Map<String, String> data = Map.of("url", "/chat/" + conversation.getId(),
                "conversationId", conversation.getId().toString());
        Set<UUID> forMention = new HashSet<>(always);
        forMention.retainAll(mentioned);
        Set<UUID> forReply = new HashSet<>(always);
        forReply.removeAll(mentioned);
        String where = place == null ? "" : " · " + place;
        push.notify(forMention, author.getDisplayName() + " oznacza Cię" + where, preview, data);
        push.notify(forReply, author.getDisplayName() + " odpowiada Ci" + where, preview, data);
        push.notify(regular, title, body, data);
    }

    private static String notificationTitle(ChatConversation conversation) {
        return switch (conversation.getKind()) {
            case DIRECT -> null;
            case STORE -> conversation.getName() != null ? conversation.getName()
                    : "Cały sklep " + conversation.getStore().getNumber();
            case GROUP, SYSTEM -> conversation.getName();
        };
    }

    @Transactional(readOnly = true)
    public void typing(UUID userId, UUID conversationId) {
        AppUser me = user(userId);
        ChatConversation conversation = visible(me, conversationId);
        if (!typing.typing(conversationId, userId)) {
            return;
        }
        Set<UUID> others = new HashSet<>(audience(conversation));
        others.remove(userId);
        announce(conversation, others, "typing", Map.of("userId", userId, "name", me.getDisplayName()));
    }

    /**
     * Załącznik do pobrania albo ({@code view}) zdjęcie, film albo głosówka do pokazania w rozmowie. Zdjęcie z R2 to przekierowanie na
     * podpisany adres (pobranie z nazwą pliku, podgląd bez niej), po {@link #IMAGE_TTL} „wygasło”.
     */
    @Transactional(readOnly = true)
    public StoredFile attachment(UUID userId, UUID attachmentId, boolean view) {
        AppUser me = user(userId);
        ChatAttachment attachment = attachments.findWithMessage(attachmentId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego pliku"));
        ChatMessage message = attachment.getMessage();
        visible(me, message.getConversation().getId());
        if (message.getRetractedAt() != null && !moderates(message.getConversation(), me)) {
            throw ApiException.notFound("Wiadomość została usunięta");
        }
        if (view && attachment.getKind() == ChatAttachmentKind.FILE) {
            throw ApiException.notFound("Ten plik można tylko pobrać");
        }
        if (attachment.getExpiresAt() != null && !attachment.getExpiresAt().isAfter(Instant.now())) {
            throw ApiException.notFound(attachment.getKind() == ChatAttachmentKind.IMAGE ? "Zdjęcie wygasło"
                    : attachment.getKind() == ChatAttachmentKind.VIDEO ? "Film wygasł" : "Plik wygasł");
        }
        if (attachment.getStorageKey() != null) {
            if (!privateStorage.enabled()) {
                throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "Serwer nie ma połączenia z plikami zdjęć");
            }
            return new StoredFile(attachment.getFileName(), attachment.getContentType(), null,
                    privateStorage.signedUrl(attachment.getStorageKey(), IMAGE_URL_VALIDITY,
                            view ? null : attachment.getFileName()));
        }
        byte[] content = crypto.openFile(attachment.getStoredContent());
        if (content == null) {
            throw ApiException.notFound("Nie da się odczytać pliku");
        }
        return new StoredFile(attachment.getFileName(), attachment.getContentType(), content);
    }

    // ---------------------------------------------------------------- oznaczenia

    /** Oznaczenie gotowe do zapisu: kogo oznacza (członkowie rozmowy). */
    record Resolved(ChatMentionKind kind, UUID targetId, String label, Set<UUID> recipients) {
    }

    /** Dział z członkami rozmowy, którzy w nim pracują (stałe stanowisko w Pracownikach). */
    private record MentionTarget(UUID id, String name, Set<UUID> userIds) {
    }

    /**
     * Oznaczenia z żądania: {@code user:<id>} (członek rozmowy), {@code department:<id>} (dział, w którym pracuje
     * któryś z członków), {@code all}. Nazwę do treści bierze serwer, nie przeglądarka.
     */
    List<Resolved> resolveMentions(ChatConversation conversation, AppUser me, List<AppUser> people,
            List<String> tokens) {
        if (tokens == null || tokens.isEmpty()) {
            return List.of();
        }
        if (tokens.size() > MAX_MENTIONS) {
            throw ApiException.badRequest("W jednej wiadomości oznaczysz najwyżej " + MAX_MENTIONS + " osób i działów");
        }
        Map<UUID, AppUser> byId = byId(people);
        Map<UUID, MentionTarget> departments = null;
        Map<String, Resolved> result = new LinkedHashMap<>();
        for (String raw : tokens) {
            String token = raw == null ? "" : raw.strip();
            if (token.equals("all")) {
                if (conversation.getKind() == ChatKind.DIRECT) {
                    throw ApiException.badRequest("W rozmowie dwóch osób oznaczasz samą osobę");
                }
                if (!canMentionAll(conversation, me)) {
                    throw ApiException.forbidden("„@wszyscy” w czacie całego sklepu oznacza zarządzający czatem");
                }
                result.putIfAbsent(token, new Resolved(ChatMentionKind.ALL, null, "wszyscy",
                        new HashSet<>(byId.keySet())));
            } else if (token.startsWith("user:")) {
                AppUser user = byId.get(uuid(token.substring("user:".length())));
                if (user == null) {
                    throw ApiException.badRequest("Oznaczysz tylko osobę z tej rozmowy");
                }
                result.putIfAbsent(token, new Resolved(ChatMentionKind.USER, user.getId(), user.getDisplayName(),
                        Set.of(user.getId())));
            } else if (token.startsWith("department:")) {
                if (conversation.getKind() == ChatKind.DIRECT) {
                    throw ApiException.badRequest("W rozmowie dwóch osób oznaczasz samą osobę");
                }
                if (departments == null) {
                    departments = departments(people);
                }
                MentionTarget department = departments.get(uuid(token.substring("department:".length())));
                if (department == null) {
                    throw ApiException.badRequest("Oznaczysz tylko dział, w którym pracuje ktoś z tej rozmowy");
                }
                result.putIfAbsent(token, new Resolved(ChatMentionKind.DEPARTMENT, department.id(), department.name(),
                        department.userIds()));
            } else {
                throw ApiException.badRequest("Nieznane oznaczenie: " + token);
            }
        }
        return List.copyOf(result.values());
    }

    /**
     * {@code @wszyscy}: w grupie każdy, w czacie całego sklepu tylko zarządzający czatem, w rozmowie dwóch osób nikt
     * (tam „wszyscy” i działy nic nie znaczą: oznacza się samą osobę).
     */
    private boolean canMentionAll(ChatConversation conversation, AppUser me) {
        if (isPrivate(conversation)) {
            return false;
        }
        return conversation.getKind() != ChatKind.STORE || moderates(conversation, me);
    }

    /** Działy członków rozmowy (po stałym stanowisku aktywnego wpisu pracownika). */
    private Map<UUID, MentionTarget> departments(List<AppUser> people) {
        if (people.isEmpty()) {
            return Map.of();
        }
        Map<UUID, MentionTarget> result = new LinkedHashMap<>();
        for (StaffEmployee employee : employees.findActiveOfUsers(ids(people))) {
            StaffDepartment department = employee.getPosition().getDepartment();
            if (department.getDeletedAt() != null) {
                continue;
            }
            result.computeIfAbsent(department.getId(),
                    id -> new MentionTarget(id, department.getName(), new LinkedHashSet<>()))
                    .userIds().add(employee.getUser().getId());
        }
        return result;
    }

    private static UUID uuid(String value) {
        try {
            return UUID.fromString(value);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest("Nieznane oznaczenie");
        }
    }

    // ---------------------------------------------------------------- obecność

    @Transactional
    public void touchPresence(UUID userId) {
        conversations.touchPresence(userId);
    }

    /** Panel osób sklepu: w pracy (zmiana w grafiku teraz albo odbita karta), niżej reszta z ostatnią aktywnością. */
    @Transactional(readOnly = true)
    public ChatDtos.People people(UUID storeId, boolean hours) {
        List<AppUser> list = members.findUsersOfStores(List.of(storeId));
        Map<UUID, AppUser> byId = byId(list);
        List<StaffTimeService.OnDuty> duty = staffTime.onDuty(storeId).stream()
                .filter(person -> byId.containsKey(person.userId())).toList();
        Map<UUID, Instant> seen = list.isEmpty() ? Map.of()
                : conversations.findSeen(ids(list)).stream().collect(Collectors.toMap(
                        ChatConversationRepository.Seen::getUserId, ChatConversationRepository.Seen::getLastSeenAt));
        Map<UUID, String> photos = avatarUrls(ids(list));
        Instant onlineSince = Instant.now().minus(ONLINE);
        Set<UUID> working = duty.stream().map(StaffTimeService.OnDuty::userId).collect(Collectors.toSet());
        List<ChatDtos.Working> workingList = duty.stream()
                .sorted(Comparator.comparing((StaffTimeService.OnDuty person) -> person.since() == null)
                        .thenComparing(person -> person.start(), Comparator.nullsLast(Comparator.naturalOrder()))
                        .thenComparing(person -> byId.get(person.userId()).getDisplayName().toLowerCase()))
                .map(person -> {
                    Instant last = seen.get(person.userId());
                    return new ChatDtos.Working(person.userId(), byId.get(person.userId()).getDisplayName(),
                            photos.get(person.userId()), person.position(), hours ? person.start() : null,
                            hours ? person.end() : null, hours ? person.since() : null, person.since() != null,
                            last, last != null && last.isAfter(onlineSince));
                }).toList();
        List<ChatDtos.Other> others = list.stream().filter(user -> !working.contains(user.getId()))
                .map(user -> {
                    Instant last = seen.get(user.getId());
                    return new ChatDtos.Other(user.getId(), user.getDisplayName(), photos.get(user.getId()),
                            user.rankNameIn(storeId), last, last != null && last.isAfter(onlineSince));
                })
                .sorted(Comparator.comparing(ChatDtos.Other::online).reversed()
                        .thenComparing(ChatDtos.Other::lastSeenAt, Comparator.nullsLast(Comparator.reverseOrder()))
                        .thenComparing(other -> other.name().toLowerCase()))
                .toList();
        return new ChatDtos.People(hours, workingList, others);
    }

    // ---------------------------------------------------------------- dostęp

    List<ChatConversation> visible(AppUser me) {
        List<UUID> storeIds = myStores(me).stream().map(Store::getId).toList();
        List<ChatConversation> result = new ArrayList<>();
        if (!storeIds.isEmpty()) {
            conversations.ensureStoreChats(storeIds);
            result.addAll(conversations.findStoreChats(storeIds));
        }
        // Grupa sklepu tylko póki konto ma dostęp do sklepu (odpięty albo przeniesiony traci jego grupy).
        conversations.findOfMember(me.getId()).stream()
                .filter(conversation -> conversation.getStore() == null
                        || storeIds.contains(conversation.getStore().getId()))
                .forEach(result::add);
        if (!result.isEmpty()) {
            conversations.startReading(result.stream().map(ChatConversation::getId).toList(), me.getId(),
                    Instant.now());
        }
        return result;
    }

    ChatConversation visible(AppUser me, UUID conversationId) {
        ChatConversation conversation = conversations.findWithStore(conversationId)
                .filter(found -> found.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej rozmowy"));
        boolean sees = switch (conversation.getKind()) {
            case STORE -> hasStore(me, conversation.getStore());
            case GROUP -> (conversation.getStore() == null || hasStore(me, conversation.getStore()))
                    && members.isMember(conversationId, me.getId());
            case DIRECT, SYSTEM -> members.isMember(conversationId, me.getId());
        };
        if (!sees) {
            throw ApiException.notFound("Nie ma takiej rozmowy");
        }
        return conversation;
    }

    // ---------------------------------------------------------------- nazwa i logo

    @Transactional
    public ChatDtos.LogoChange setLogo(UUID userId, UUID conversationId, MultipartFile file) {
        AppUser me = user(userId);
        ChatConversation conversation = editable(me, conversationId);
        byte[] content = ScanFiles.content(file);
        String type = ScanFiles.contentType(content);
        if (type == null || !type.startsWith("image/")) {
            throw ApiException.badRequest("Logo to obrazek JPG, PNG albo WEBP");
        }
        if (content.length > MAX_LOGO_BYTES) {
            throw ApiException.badRequest("Logo może mieć najwyżej 2 MB");
        }
        UUID previous = logos.findActiveOf(conversationId).map(logo -> {
            logo.markDeleted(me);
            return logo.getId();
        }).orElse(null);
        logos.flush();
        logos.save(new ChatLogo(conversation, type, content, me));
        systemMessage(conversation, me, "zmienia logo");
        announce(conversation, audience(conversation), "conversation", Map.of());
        return new ChatDtos.LogoChange(summaries(List.of(conversation), me, storeId(conversation)).getFirst(),
                previous);
    }

    @Transactional
    public ChatDtos.LogoChange removeLogo(UUID userId, UUID conversationId) {
        AppUser me = user(userId);
        ChatConversation conversation = editable(me, conversationId);
        ChatLogo logo = logos.findActiveOf(conversationId)
                .orElseThrow(() -> ApiException.notFound("Ta rozmowa nie ma logo"));
        logo.markDeleted(me);
        systemMessage(conversation, me, "usuwa logo");
        announce(conversation, audience(conversation), "conversation", Map.of());
        return new ChatDtos.LogoChange(summaries(List.of(conversation), me, storeId(conversation)).getFirst(),
                logo.getId());
    }

    /** „Przywróć”: wcześniejsze logo wraca, a obecne (jeśli jest) dostaje znacznik. */
    @Transactional
    public ChatDtos.Conversation restoreLogo(UUID userId, UUID conversationId, UUID logoId) {
        AppUser me = user(userId);
        ChatConversation conversation = editable(me, conversationId);
        ChatLogo logo = logos.findOf(conversationId, logoId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego logo"));
        if (logo.getDeletedAt() != null) {
            logos.findActiveOf(conversationId).ifPresent(current -> current.markDeleted(me));
            logos.flush();
            logo.restore();
            systemMessage(conversation, me, "przywraca logo");
            announce(conversation, audience(conversation), "conversation", Map.of());
        }
        return summaries(List.of(conversation), me, storeId(conversation)).getFirst();
    }

    @Transactional(readOnly = true)
    public StoredFile logo(UUID userId, UUID conversationId, UUID logoId) {
        AppUser me = user(userId);
        visible(me, conversationId);
        ChatLogo logo = logos.findOf(conversationId, logoId).filter(found -> found.getDeletedAt() == null)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiego logo"));
        return new StoredFile("logo", logo.getContentType(), logo.getContent());
    }

    /** Nazwę i logo czatu sklepu albo grupy zmienia zarządzający czatem (rozmowa dwóch osób ich nie ma). */
    private boolean canEdit(ChatConversation conversation, AppUser me) {
        return leads(conversation, me);
    }

    /**
     * Kto prowadzi rozmowę (nazwa, logo, członkowie, kto może pisać): zarządzający czatem, a w grupie niezależnej od
     * sklepu po wyjściu założyciela osoba najdłużej w grupie. Treść cofniętych widzi tylko {@link #moderates}.
     */
    private boolean leads(ChatConversation conversation, AppUser me) {
        if (isPrivate(conversation)) {
            return false;
        }
        return moderates(conversation, me) || conversation.getStore() == null
                && members.findLeader(conversation.getId()).filter(me.getId()::equals).isPresent();
    }

    /** Rozmowa dwóch osób i wiadomości od aplikacji: nikt ich nie prowadzi i nie ma w nich działów, nawet dla właściciela. */
    private static boolean isPrivate(ChatConversation conversation) {
        return conversation.getKind() == ChatKind.DIRECT || conversation.getKind() == ChatKind.SYSTEM;
    }

    /** W grupie „piszą tylko zarządzający” reszta czyta, reaguje i głosuje w ankietach. */
    boolean canPost(ChatConversation conversation, AppUser me) {
        return conversation.getKind() != ChatKind.SYSTEM
                && (!conversation.isAdminsOnlyPost() || leads(conversation, me));
    }

    void requirePosting(ChatConversation conversation, AppUser me) {
        if (!canPost(conversation, me)) {
            throw ApiException.forbidden(conversation.getKind() == ChatKind.SYSTEM
                    ? "Tu pisze tylko aplikacja" : "W tej grupie piszą tylko zarządzający czatem");
        }
    }

    /** Przypina każdy, kto pisze w grupie albo rozmowie dwóch osób, a w czacie całego sklepu zarządzający czatem. */
    boolean canPin(ChatConversation conversation, AppUser me) {
        return conversation.getKind() == ChatKind.STORE ? leads(conversation, me) : canPost(conversation, me);
    }

    /** Informacja systemowa („Anna dodaje: Jan”) to nie wiadomość osoby: bez reakcji, cofania i reszty. */
    static void requireOrdinary(ChatMessage message) {
        if (message.isSystem()) {
            throw ApiException.badRequest("Tego nie zrobisz z informacją o zmianie w grupie");
        }
    }

    ChatConversation editable(AppUser me, UUID conversationId) {
        ChatConversation conversation = visible(me, conversationId);
        if (!canEdit(conversation, me)) {
            throw ApiException.forbidden("Nazwę i logo zmienia osoba z uprawnieniem do zarządzania czatem");
        }
        return conversation;
    }

    private static String logoUrl(UUID conversationId, UUID logoId) {
        return logoId == null ? null : "/api/chat/conversations/" + conversationId + "/logo/" + logoId;
    }

    private ChatConversation managed(AppUser me, UUID conversationId) {
        ChatConversation conversation = visible(me, conversationId);
        if (!canManage(conversation, me)) {
            throw ApiException.forbidden("Członków grupy zmienia osoba z uprawnieniem do zarządzania czatem");
        }
        return conversation;
    }

    ChatMessage message(AppUser me, UUID messageId) {
        ChatMessage message = messages.findWithConversation(messageId)
                .orElseThrow(() -> ApiException.notFound("Nie ma takiej wiadomości"));
        visible(me, message.getConversation().getId());
        return message;
    }

    /**
     * Zarządzający czatem widzi treść cofniętych wiadomości i cofa cudze. Rozmowa dwóch osób jest prywatna: nikt jej
     * nie moderuje, każdy cofa tylko swoje. Grupę niezależną od sklepu prowadzi jej założyciel (i właściciel), a nie
     * każdy jej członek z uprawnieniem do czatu w jakimś sklepie.
     */
    boolean moderates(ChatConversation conversation, AppUser me) {
        if (isPrivate(conversation)) {
            return false;
        }
        if (me.isOwner()) {
            return true;
        }
        if (conversation.getStore() != null) {
            return chatEdit(me, conversation.getStore().getId());
        }
        return createdBy(conversation, me);
    }

    private boolean canManage(ChatConversation conversation, AppUser me) {
        return conversation.getKind() == ChatKind.GROUP && leads(conversation, me);
    }

    private boolean chatEdit(AppUser me, UUID storeId) {
        if (me.isOwner()) {
            return true;
        }
        StoreRole rank = me.rankIn(storeId);
        PermissionLevel level = rank == null ? null : rank.effectivePermissions().get(PermissionCategory.CHAT);
        return level != null && level.includes(PermissionLevel.EDIT);
    }

    private boolean anyChatEdit(AppUser me) {
        return me.isOwner() || myStores(me).stream().anyMatch(store -> chatEdit(me, store.getId()));
    }

    private static boolean createdBy(ChatConversation conversation, AppUser me) {
        return conversation.getCreatedBy() != null && conversation.getCreatedBy().getId().equals(me.getId());
    }

    static boolean mine(ChatMessage message, AppUser me) {
        return message.getAuthor() != null && message.getAuthor().getId().equals(me.getId());
    }

    private static boolean canRestore(ChatMessage message, AppUser me) {
        return mine(message, me) && message.getRetractedBy() != null
                && message.getRetractedBy().getId().equals(me.getId());
    }

    boolean hasStore(AppUser me, Store store) {
        return myStores(me).stream().anyMatch(mine -> mine.getId().equals(store.getId()));
    }

    private List<Store> myStores(AppUser me) {
        return me.isOwner() ? stores.findActiveOrdered()
                : me.getStores().stream().filter(Store::isActive).toList();
    }

    /** Osoby, które mogą być w rozmowie: ze sklepu albo (bez sklepu) z któregokolwiek z moich sklepów. */
    List<AppUser> candidates(AppUser me, Store store) {
        Collection<UUID> storeIds = store != null ? List.of(store.getId())
                : myStores(me).stream().map(Store::getId).toList();
        return storeIds.isEmpty() ? List.of() : members.findUsersOfStores(storeIds);
    }

    /**
     * Członkowie rozmowy: przy czacie sklepu wszyscy z dostępem do sklepu, przy grupie sklepu tylko ci z członków,
     * którzy dalej mają dostęp do sklepu.
     */
    List<AppUser> memberUsers(ChatConversation conversation) {
        if (conversation.getKind() == ChatKind.STORE) {
            return members.findUsersOfStores(List.of(conversation.getStore().getId()));
        }
        Set<UUID> withAccess = conversation.getStore() == null ? null
                : new HashSet<>(ids(members.findUsersOfStores(List.of(conversation.getStore().getId()))));
        return members.findActive(List.of(conversation.getId())).stream().map(ChatMember::getUser)
                .filter(user -> withAccess == null || withAccess.contains(user.getId()))
                .sorted(Comparator.comparing(user -> user.getDisplayName().toLowerCase())).toList();
    }

    /** Komu wysłać wiadomość na żywo o zmianie w rozmowie. */
    Set<UUID> audience(ChatConversation conversation) {
        return new HashSet<>(ids(memberUsers(conversation)));
    }

    void announce(ChatConversation conversation, Collection<UUID> userIds, String type,
            Map<String, ?> fields) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("type", type);
        message.put("conversationId", conversation.getId());
        message.putAll(fields);
        live.publishToUsers(userIds, "chat", message);
    }

    // ---------------------------------------------------------------- odpowiedzi

    List<ChatDtos.Conversation> summaries(List<ChatConversation> list, AppUser me, UUID currentStoreId) {
        if (list.isEmpty()) {
            return List.of();
        }
        List<UUID> ids = list.stream().map(ChatConversation::getId).toList();
        Map<UUID, Set<UUID>> storeAccess = new HashMap<>();
        Map<UUID, ChatConversation> byConversation = list.stream()
                .collect(Collectors.toMap(ChatConversation::getId, Function.identity(), (a, b) -> a));
        Map<UUID, List<ChatMember>> membersOf = members.findActive(ids).stream()
                .filter(member -> {
                    Store store = byConversation.get(member.getConversation().getId()).getStore();
                    return store == null || storeAccess.computeIfAbsent(store.getId(),
                            id -> new HashSet<>(ids(members.findUsersOfStores(List.of(id)))))
                            .contains(member.getUser().getId());
                })
                .collect(Collectors.groupingBy(member -> member.getConversation().getId()));
        Map<UUID, Long> unread = conversations.countUnread(ids, me.getId()).stream().collect(Collectors.toMap(
                ChatConversationRepository.Unread::getConversationId, ChatConversationRepository.Unread::getUnread));
        Map<UUID, Long> unreadMentions = mentions.countUnread(ids, me.getId()).stream().collect(Collectors.toMap(
                ChatMentionRepository.UnreadMentions::getConversationId,
                ChatMentionRepository.UnreadMentions::getUnread));
        Map<UUID, UUID> logoOf = logos.findActive(ids).stream().collect(Collectors.toMap(
                ChatLogoRepository.Active::getConversationId, ChatLogoRepository.Active::getId, (a, b) -> a));
        Map<UUID, ChatConversationRepository.LastMessage> last = conversations.findLastMessages(ids, me.getId())
                .stream()
                .collect(Collectors.toMap(ChatConversationRepository.LastMessage::getConversationId,
                        Function.identity()));
        Set<UUID> local = new HashSet<>();
        if (currentStoreId != null) {
            local.addAll(members.findAssignedIds(currentStoreId));
        }
        Map<UUID, AppUser> peers = new HashMap<>();
        list.stream().filter(conversation -> conversation.getKind() == ChatKind.DIRECT).forEach(conversation ->
                membersOf.getOrDefault(conversation.getId(), List.of()).stream()
                        .map(ChatMember::getUser).filter(user -> !user.getId().equals(me.getId())).findFirst()
                        .or(() -> conversation.isSelf() ? Optional.of(me) : Optional.empty())
                        .ifPresent(peer -> peers.put(conversation.getId(), peer)));
        Map<UUID, String> photos = avatarUrls(peers.values().stream().map(AppUser::getId).toList());
        Map<UUID, ChatConversationState> states = extras.states(me.getId());
        Map<UUID, ChatDtos.Status> statuses = statuses(list, last, membersOf, me);
        return list.stream().map(conversation -> {
            ChatConversationState state = states.get(conversation.getId());
            AppUser peerUser = peers.get(conversation.getId());
            ChatDtos.Person peer = peerUser == null ? null
                    : mapper.toPerson(peerUser, photos.get(peerUser.getId()));
            boolean isLocal = conversation.getKind() == ChatKind.DIRECT
                    ? peerUser != null && (local.contains(peerUser.getId()) || peerUser.isOwner())
                    : conversation.getKind() == ChatKind.SYSTEM || conversation.getStore() != null
                            && conversation.getStore().getId().equals(currentStoreId);
            ChatConversationRepository.LastMessage lastMessage = last.get(conversation.getId());
            return mapper.toConversation(conversation, peer,
                    membersOf.getOrDefault(conversation.getId(), List.of()).size(),
                    lastMessage(lastMessage, statuses.get(conversation.getId()),
                            conversation.getKind() == ChatKind.SYSTEM ? conversation.getName() : null),
                    unread.getOrDefault(conversation.getId(), 0L), unreadMentions.getOrDefault(conversation.getId(), 0L),
                    isLocal, canManage(conversation, me), canEdit(conversation, me),
                    logoUrl(conversation.getId(), logoOf.get(conversation.getId())),
                    state != null && state.getPinnedAt() != null, archived(state),
                    state != null && state.isMarkedUnread(), canPost(conversation, me));
        // Przypięte na górze (też od najświeższej), reszta od najświeższej wiadomości.
        }).sorted(Comparator.comparing((ChatDtos.Conversation summary) -> !summary.pinned())
                .thenComparing(ChatDtos.Conversation::lastMessageAt,
                        Comparator.nullsLast(Comparator.reverseOrder()))).toList();
    }

    /** Ptaszki przy ostatniej wiadomości rozmowy, tylko gdy jest moja: jedno zapytanie na całą listę. */
    private Map<UUID, ChatDtos.Status> statuses(List<ChatConversation> list,
            Map<UUID, ChatConversationRepository.LastMessage> last, Map<UUID, List<ChatMember>> membersOf,
            AppUser me) {
        List<ChatConversation> mineLast = list.stream().filter(conversation -> {
            ChatConversationRepository.LastMessage message = last.get(conversation.getId());
            return message != null && me.getId().equals(message.getAuthorId()) && message.getRetractedAt() == null;
        }).toList();
        if (mineLast.isEmpty()) {
            return Map.of();
        }
        Map<UUID, List<ChatConversationRepository.Receipt>> receipts = conversations
                .findReceipts(mineLast.stream().map(ChatConversation::getId).toList()).stream()
                .collect(Collectors.groupingBy(ChatConversationRepository.Receipt::getConversationId));
        Map<UUID, ChatDtos.Status> result = new HashMap<>();
        for (ChatConversation conversation : mineLast) {
            Set<UUID> others = conversation.getKind() == ChatKind.STORE ? audience(conversation)
                    : membersOf.getOrDefault(conversation.getId(), List.of()).stream()
                            .map(member -> member.getUser().getId()).collect(Collectors.toCollection(HashSet::new));
            others.remove(me.getId());
            List<ChatConversationRepository.Receipt> all = receipts.getOrDefault(conversation.getId(), List.of());
            Instant at = last.get(conversation.getId()).getCreatedAt();
            Set<UUID> read = reads(all, me.getId()).stream().filter(state -> !state.lastReadAt().isBefore(at))
                    .map(ChatDtos.Read::userId).collect(Collectors.toSet());
            Set<UUID> delivered = all.stream().filter(receipt -> !receipt.getDeliveredAt().isBefore(at))
                    .map(ChatConversationRepository.Receipt::getUserId).collect(Collectors.toSet());
            result.put(conversation.getId(), read.containsAll(others) ? ChatDtos.Status.READ
                    : delivered.containsAll(others) ? ChatDtos.Status.DELIVERED : ChatDtos.Status.SENT);
        }
        return result;
    }

    /** {@code sender}: autor wiadomości bez konta (aplikacja). */
    private ChatDtos.LastMessage lastMessage(ChatConversationRepository.LastMessage last, ChatDtos.Status status,
            String sender) {
        if (last == null) {
            return null;
        }
        boolean retracted = last.getRetractedAt() != null;
        String body = retracted ? null : ChatFormat.plain(crypto.openText(last.getBody()));
        if (body != null && body.isEmpty() && last.getContactName() != null) {
            body = "Kontakt: " + last.getContactName();
        }
        if (body != null && last.getPoll()) {
            body = "Ankieta: " + body;
        }
        return new ChatDtos.LastMessage(last.getAuthorId(), sender != null ? sender : last.getAuthorName(),
                body == null ? null : shortened(body), retracted ? 0 : last.getAttachmentCount(), retracted,
                last.getCreatedAt(), retracted ? 0 : last.getImageCount(), retracted ? 0 : last.getGifCount(),
                retracted ? 0 : last.getVideoCount(), retracted ? null : last.getVoiceMs(),
                !retracted && last.getPoll(), status);
    }

    List<ChatDtos.Message> toMessages(List<ChatMessage> list, AppUser me, boolean moderator,
            Map<UUID, String> photos) {
        if (list.isEmpty()) {
            return List.of();
        }
        List<UUID> messageIds = list.stream().map(ChatMessage::getId).toList();
        Map<UUID, List<ChatDtos.Mention>> mentionsOf = mentions.findOfMessages(messageIds).stream()
                .collect(Collectors.groupingBy(mention -> mention.getMessage().getId(), Collectors.mapping(
                        mention -> new ChatDtos.Mention(mention.getKind(), mention.getTargetId(), mention.getLabel()),
                        Collectors.toList())));
        Set<UUID> mentioningMe = new HashSet<>(mentions.findMentioning(messageIds, me.getId()));
        Map<UUID, List<ChatDtos.Attachment>> files = attachments.findOfMessages(messageIds).stream()
                .collect(Collectors.groupingBy(ChatAttachmentRepository.Summary::getMessageId,
                        Collectors.mapping(mapper::toAttachment, Collectors.toList())));
        List<UUID> replyIds = list.stream().map(ChatMessage::getReplyTo).filter(Objects::nonNull)
                .map(ChatMessage::getId).distinct().toList();
        Map<UUID, List<ChatAttachmentRepository.Summary>> replyFiles = replyIds.isEmpty() ? Map.of()
                : attachments.findOfMessages(replyIds).stream()
                        .collect(Collectors.groupingBy(ChatAttachmentRepository.Summary::getMessageId));
        Set<UUID> starred = extras.starred(me.getId(), messageIds);
        Map<UUID, ChatDtos.Poll> polls = extras.polls(list, me.getId(), this::avatarUrls);
        Map<UUID, ChatDtos.Notice> notices = extras.notices(list);
        Map<UUID, List<ChatDtos.Reaction>> reactionsOf = reactionsOf(messageIds, me.getId());
        Map<UUID, String> contactPhotos = avatarUrls(list.stream().map(ChatMessage::getContactUser)
                .filter(Objects::nonNull).map(AppUser::getId).distinct().toList());
        return list.stream().map(message -> {
            boolean retracted = message.getRetractedAt() != null;
            boolean hidden = retracted && !moderator;
            UUID authorId = message.getAuthor() == null ? null : message.getAuthor().getId();
            return mapper.toMessage(message, hidden ? null : crypto.openText(message.getStoredBody()),
                    authorName(message), authorId == null ? null : photos.get(authorId), retracted,
                    hidden ? List.of() : files.getOrDefault(message.getId(), List.of()),
                    hidden ? List.of() : mentionsOf.getOrDefault(message.getId(), List.of()),
                    !retracted && mentioningMe.contains(message.getId()),
                    !retracted && !message.isSystem() && mine(message, me), retracted && canRestore(message, me),
                    hidden ? null : reply(message.getReplyTo(), replyFiles),
                    retracted ? List.of() : reactionsOf.getOrDefault(message.getId(), List.of()),
                    hidden || message.getContactUser() == null ? null : mapper.toPerson(message.getContactUser(),
                            contactPhotos.get(message.getContactUser().getId())),
                    starred.contains(message.getId()), hidden ? null : polls.get(message.getId()),
                    editableUntil(message, me), notices.get(message.getId()));
        }).toList();
    }

    private static String authorName(ChatMessage message) {
        if (message.getAuthor() != null) {
            return message.getAuthor().getDisplayName();
        }
        return message.getConversation().getKind() == ChatKind.SYSTEM ? ChatConversation.SYSTEM_NAME : null;
    }

    /**
     * Do kiedy autor może zmienić treść; {@code null} = nie może: cudza, cofnięta, systemowa, przekazana dalej,
     * ankieta, kontakt i wiadomość bez treści (samo zdjęcie, głosówka).
     */
    Instant editableUntil(ChatMessage message, AppUser me) {
        if (!mine(message, me) || message.getRetractedAt() != null || message.isSystem() || message.isForwarded()
                || message.isPoll() || message.getContactUser() != null
                || crypto.openText(message.getStoredBody()).isEmpty()) {
            return null;
        }
        Instant until = message.getCreatedAt().plus(EDIT_TIME);
        return until.isAfter(Instant.now()) ? until : null;
    }

    /** Reakcje wiadomości: emotki w kolejności pierwszej reakcji, z liczbą osób i imionami. */
    private Map<UUID, List<ChatDtos.Reaction>> reactionsOf(List<UUID> messageIds, UUID meId) {
        Map<UUID, Map<String, List<ChatReactionRepository.Summary>>> grouped = new HashMap<>();
        for (ChatReactionRepository.Summary reaction : reactions.findOfMessages(messageIds)) {
            grouped.computeIfAbsent(reaction.getMessageId(), id -> new LinkedHashMap<>())
                    .computeIfAbsent(reaction.getEmoji(), emoji -> new ArrayList<>()).add(reaction);
        }
        Map<UUID, List<ChatDtos.Reaction>> result = new HashMap<>();
        grouped.forEach((messageId, byEmoji) -> result.put(messageId, byEmoji.entrySet().stream()
                .map(entry -> new ChatDtos.Reaction(entry.getKey(), entry.getValue().size(),
                        entry.getValue().stream().anyMatch(reaction -> reaction.getUserId().equals(meId)),
                        entry.getValue().stream().map(ChatReactionRepository.Summary::getUserName).toList()))
                .toList()));
        return result;
    }

    private ChatDtos.Reply reply(ChatMessage original, Map<UUID, List<ChatAttachmentRepository.Summary>> filesOf) {
        if (original == null) {
            return null;
        }
        boolean retracted = original.getRetractedAt() != null;
        String body = retracted ? null : ChatFormat.plain(crypto.openText(original.getStoredBody()));
        if (body != null && body.isEmpty() && original.getContactUser() != null) {
            body = "Kontakt: " + original.getContactUser().getDisplayName();
        }
        if (body != null && original.isPoll()) {
            body = "Ankieta: " + body;
        }
        AppUser author = original.getAuthor();
        List<ChatAttachmentRepository.Summary> files = retracted ? List.of()
                : filesOf.getOrDefault(original.getId(), List.of());
        ChatAttachmentRepository.Summary first = files.isEmpty() ? null : files.getFirst();
        UUID imageId = files.stream().filter(file -> file.getKind() == ChatAttachmentKind.IMAGE
                && (file.getExpiresAt() == null || file.getExpiresAt().isAfter(Instant.now())))
                .map(ChatAttachmentRepository.Summary::getId).findFirst().orElse(null);
        return new ChatDtos.Reply(original.getId(), author == null ? null : author.getId(),
                author == null ? null : author.getDisplayName(), body == null ? null : shortened(body),
                files.size(), retracted, first == null ? null : first.getKind(),
                first == null ? null : first.getDurationMs(), imageId);
    }

    Map<UUID, String> avatarUrls(Collection<UUID> userIds) {
        if (userIds.isEmpty()) {
            return Map.of();
        }
        Map<UUID, String> result = new HashMap<>();
        avatars.findSummaries(userIds).forEach(avatar -> result.put(avatar.getUserId(),
                images.url(avatar.getStorageKey(), "/api/auth/avatar/" + avatar.getId())));
        return result;
    }

    private static List<UUID> authorIds(ChatMessage message) {
        return message.getAuthor() == null ? List.of() : List.of(message.getAuthor().getId());
    }

    static UUID storeId(ChatConversation conversation) {
        return conversation.getStore() == null ? null : conversation.getStore().getId();
    }

    private static List<UUID> ids(Collection<AppUser> list) {
        return list.stream().map(AppUser::getId).toList();
    }

    private static Map<UUID, AppUser> byId(Collection<AppUser> list) {
        Map<UUID, AppUser> result = new LinkedHashMap<>();
        list.forEach(user -> result.put(user.getId(), user));
        return result;
    }

    private static String fileName(MultipartFile file) {
        String name = file.getOriginalFilename();
        if (name == null || name.isBlank()) {
            return "plik";
        }
        name = name.replace('\\', '/');
        name = name.substring(name.lastIndexOf('/') + 1).strip();
        return name.isEmpty() ? "plik" : name.length() > 200 ? name.substring(name.length() - 200) : name;
    }

    AppUser user(UUID userId) {
        return users.findWithRoleById(userId).orElseThrow(() -> ApiException.notFound("Nie ma takiego konta"));
    }
}
