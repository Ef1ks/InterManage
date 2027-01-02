package com.intermanage.backend.chat.dto;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.chat.entity.ChatAttachmentKind;
import com.intermanage.backend.chat.entity.ChatKind;
import com.intermanage.backend.chat.entity.ChatNoticeKind;
import com.intermanage.backend.chat.entity.ChatMentionKind;
import com.intermanage.backend.chat.entity.ChatTheme;
import com.intermanage.backend.chat.entity.ChatUserSettings;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Odpowiedzi i żądania czatu. */
public final class ChatDtos {

    private ChatDtos() {
    }

    public record Person(UUID id, String name, String avatarUrl) {
    }

    /**
     * Rozmowa na liście. {@code local}: należy do sklepu, w którym jest użytkownik (czat i grupy tego sklepu,
     * rozmowa z osobą z tego sklepu), reszta stoi niżej, w czatach niezależnych od sklepu. {@code pinned},
     * {@code archived} i {@code markedUnread} to układ listy tego konta; {@code adminsOnly}: piszą tylko zarządzający
     * ({@code canPost} = czy ja mogę); {@code self}: rozmowa z samym sobą (notatki).
     */
    public record Conversation(UUID id, ChatKind kind, UUID storeId, String storeNumber, String storeName, String name,
            Person peer, int memberCount, LastMessage lastMessage, Instant lastMessageAt, long unread,
            long unreadMentions, boolean local, boolean canManage, boolean canEdit, String logoUrl, boolean pinned,
            boolean archived, boolean markedUnread, boolean adminsOnly, boolean canPost, boolean self) {
    }

    /** Ptaszki przy mojej wiadomości: wysłana, doszła do wszystkich, wyświetlona przez wszystkich. */
    public enum Status {
        SENT, DELIVERED, READ
    }

    /**
     * Podgląd ostatniej wiadomości; cofnięta bez treści. {@code imageCount} i {@code gifCount} (część zdjęć) do podpisu
     * „Zdjęcie” / „GIF” zamiast „plik” na liście rozmów, {@code voiceMs} długość wiadomości głosowej. {@code status}
     * tylko przy mojej wiadomości.
     */
    public record LastMessage(UUID authorId, String authorName, String preview, int attachmentCount,
            boolean retracted, Instant createdAt, int imageCount, int gifCount, int videoCount, Integer voiceMs,
            boolean poll, Status status) {
    }

    /**
     * Załącznik. Zdjęcie ({@code IMAGE}) ma wymiary (miejsce na nie przed wczytaniem) i {@code expiresAt}: po tej
     * chwili zostaje sama informacja „Zdjęcie wygasło” (film tak samo). Wiadomość głosowa ({@code AUDIO}) ma długość
     * i kształt fali (liczby 0-100 po przecinku).
     */
    public record Attachment(UUID id, ChatAttachmentKind kind, String fileName, String contentType, long sizeBytes,
            Integer width, Integer height, Instant expiresAt, Integer durationMs, String waveform) {
    }

    /**
     * Wiadomość. {@code contact}: wysłana karta osoby (odbiorca może do niej napisać, patrz {@code ChatService.reachable}).
     * Cofnięta: inni dostają {@code body} puste i bez załączników („Wiadomość cofnięta”), moderator
     * (zarządzający czatem) treść, którą pokazuje na szaro. {@code system}: informacja o zmianie w grupie, a nie
     * wiadomość osoby. {@code editableUntil}: do kiedy mogę zmienić treść (puste = nie mogę). {@code notice}: tylko
     * przy wiadomości od aplikacji (rozmowa {@code SYSTEM}).
     */
    public record Message(UUID id, UUID authorId, String authorName, String authorAvatarUrl, String body,
            Instant createdAt, boolean retracted, Instant retractedAt, String retractedByName,
            List<Attachment> attachments, List<Mention> mentions, boolean mentionsMe, boolean canRetract,
            boolean canRestore, Reply replyTo, UUID clientId, List<Reaction> reactions, Person contact,
            Instant editedAt, boolean forwarded, boolean system, boolean starred, Poll poll, Instant editableUntil,
            Notice notice) {
    }

    /**
     * Sprawy do załatwienia z wiadomości od aplikacji. {@code url}: strona ze sprawą albo listą spraw, w sklepie
     * {@code storeId}; {@code mobileUrl}: ekran telefonu (puste = nie ma go), {@code computerOnly}: załatwia się na
     * komputerze. {@code doneAt}: wszystkie załatwione. {@code canFinish}: mogę oznaczyć jako zrobione, a
     * {@code canReopen} cofnąć to oznaczenie.
     */
    public record Notice(ChatNoticeKind kind, UUID storeId, String storeNumber, String title, String url,
            String mobileUrl, boolean computerOnly, List<NoticeItem> items, Instant doneAt, String doneBy,
            boolean canFinish, boolean canReopen) {
    }

    /**
     * Jedna sprawa; {@code doneBy} puste = załatwiona, ale nie wiadomo przez kogo. {@code progress}: ponowienie już
     * czeka albo działa, {@code retry}: przycisk ponowienia (puste = nie da się stąd).
     */
    public record NoticeItem(UUID id, String label, String detail, String url, Instant doneAt, String doneBy,
            String progress, NoticeRetry retry) {
    }

    /** {@code path}: {@code POST /api/stores/{storeId}/<path>}, {@code confirm}: o co zapytać przed wysłaniem. */
    public record NoticeRetry(String path, String label, String confirm) {
    }

    public record NoticeRequest(boolean done) {
    }

    /** Ankieta: pytanie jest treścią wiadomości; {@code voters} = ile osób zagłosowało. */
    public record Poll(boolean multiple, int voters, List<PollOption> options) {
    }

    public record PollOption(UUID id, String label, boolean mine, List<Person> votes) {
    }

    public record PollRequest(@NotBlank(message = "Wpisz pytanie") @Size(max = 300,
            message = "Pytanie może mieć najwyżej 300 znaków") String question, @NotNull List<String> options,
            boolean multiple, UUID clientId) {
    }

    /** Moje odpowiedzi w ankiecie; pusta lista zdejmuje głos. */
    public record VoteRequest(@NotNull List<UUID> optionIds) {
    }

    /** {@code mentions}: nowe oznaczenia w zmienionej treści (dotychczasowe zostają). */
    public record EditRequest(@NotBlank(message = "Wpisz treść wiadomości") String body, List<String> mentions) {
    }

    public record ForwardRequest(@NotNull List<UUID> messageIds, @NotNull List<UUID> conversationIds) {
    }

    public record MessagesRequest(@NotNull List<UUID> messageIds) {
    }

    public record StarRequest(@NotNull List<UUID> messageIds, boolean starred) {
    }

    /** Wiadomość z gwiazdką razem z rozmową, w której stoi. */
    public record Starred(UUID conversationId, Message message) {
    }

    /** {@code hours}: 24, 168 (7 dni) albo 720 (30 dni). */
    public record PinRequest(int hours) {
    }

    /** Wiadomość przypięta u góry rozmowy. */
    public record Pin(UUID messageId, String authorName, String preview, String pinnedByName, Instant pinnedAt,
            Instant expiresAt) {
    }

    /** Zmiana układu listy; puste pole = bez zmiany. */
    public record StateRequest(Boolean pinned, Boolean archived, Boolean markedUnread) {
    }

    public record PostingRequest(boolean adminsOnly) {
    }

    /** Reakcja emotką pod wiadomością: ile osób, czy jest wśród nich bieżące konto i kto (do podpowiedzi). */
    public record Reaction(String emoji, int count, boolean mine, List<String> names) {
    }

    public record ReactionRequest(@NotBlank(message = "Wybierz emotkę") String emoji) {
    }

    /**
     * Wiadomość, na którą ktoś odpowiada: podgląd nad odpowiedzią. Cofnięta bez treści (moderator też widzi tu tylko
     * „Wiadomość cofnięta”, treść ma w samej wiadomości). {@code attachmentKind} i {@code durationMs} opisują pierwszy
     * załącznik, {@code imageId} to jego miniatura (zdjęcie, które nie wygasło).
     */
    public record Reply(UUID id, UUID authorId, String authorName, String preview, int attachmentCount,
            boolean retracted, ChatAttachmentKind attachmentKind, Integer durationMs, UUID imageId) {
    }

    /**
     * Ustawienia czatu konta z wyciszonymi osobami i rozmowami. Rozmowy z archiwum też nie powiadamiają
     * ({@code archivedConversations}); {@code nextUnmuteAt}: kiedy najbliższe wyciszenie na czas się skończy.
     */
    public record Settings(boolean readReceipts, ChatUserSettings.Sound sound, ChatUserSettings.Tone tone,
            CustomSound customSound, List<Person> mutedUsers,
            List<UUID> mutedConversations, List<UUID> archivedConversations, Instant nextUnmuteAt) {
    }

    /** Własny dźwięk konta; {@code url} zmienia się z każdym plikiem. */
    public record CustomSound(UUID id, String name, String url) {
    }

    /** Wgranie albo usunięcie własnego dźwięku; {@code previousSoundId} do „Przywróć”. */
    public record SoundChange(Settings settings, UUID previousSoundId) {
    }

    /** {@code tone} puste = bez zmiany. */
    public record SettingsRequest(boolean readReceipts, @NotNull ChatUserSettings.Sound sound,
            ChatUserSettings.Tone tone) {
    }

    /** {@code hours}: na ile godzin (8, 168 = tydzień); puste = na zawsze. */
    public record MuteRequest(boolean muted, Integer hours) {
    }

    /**
     * Profil osoby: nick, opis i telefon wpisała sama, ranga i stanowisko są ze sklepu. {@code me} = mój profil
     * (do edycji).
     */
    public record Profile(UUID id, String name, String avatarUrl, String nickname, String about, String phone,
            String rankName, String position, Instant lastSeenAt, boolean online, boolean me) {
    }

    public record ProfileRequest(@Size(max = 40, message = "Nick może mieć najwyżej 40 znaków") String nickname,
            @Size(max = 500, message = "Opis może mieć najwyżej 500 znaków") String about,
            @Size(max = 30, message = "Numer telefonu może mieć najwyżej 30 znaków") String phone) {
    }

    /** Oznaczenie w treści: {@code @label}; {@code id} = konto albo dział (przy {@code ALL} puste). */
    public record Mention(ChatMentionKind kind, UUID id, String label) {
    }

    /** Dział do oznaczenia ({@code @dział}): ilu członków rozmowy w nim pracuje. */
    public record MentionDepartment(UUID id, String name, int memberCount) {
    }

    /** Do kiedy członek przeczytał rozmowę: z tego front liczy „wyświetlone” przy własnych wiadomościach. */
    public record Read(UUID userId, Instant lastReadAt) {
    }

    /** Do kiedy wiadomości rozmowy doszły do osoby (szare podwójne ptaszki). */
    public record Delivery(UUID userId, Instant at) {
    }

    /**
     * Rozmowa z porcją wiadomości (od najstarszej w porcji), członkami, odczytami i tym, kto teraz pisze.
     * {@code pins}: wiadomości przypięte u góry, {@code canPin}: czy mogę przypinać i odpinać.
     */
    public record Thread(Conversation conversation, List<Person> members, boolean moderator, List<Message> messages,
            boolean hasMore, List<Read> reads, List<Person> typing, List<MentionDepartment> departments,
            boolean canMentionAll, ChatTheme.Kind theme, List<Delivery> deliveries, List<Pin> pins, boolean canPin) {
    }

    /**
     * Panel osób sklepu: w pracy teraz (zmiana w grafiku albo odbita karta) i pozostali z ostatnią aktywnością.
     * {@code hours}: godziny zmian i odbić są tylko dla osób z dostępem do Czasu pracy, inni widzą samo „w pracy”.
     */
    public record People(boolean hours, List<Working> working, List<Other> others) {
    }

    /** {@code start}, {@code end}, {@code since} puste bez dostępu do Czasu pracy; {@code punched} = odbita karta. */
    public record Working(UUID userId, String name, String avatarUrl, String position, LocalTime start,
            LocalTime end, LocalDateTime since, boolean punched, Instant lastSeenAt, boolean online) {
    }

    public record Other(UUID userId, String name, String avatarUrl, String rankName, Instant lastSeenAt,
            boolean online) {
    }

    public record Unread(long total) {
    }

    /**
     * GIF z wyszukiwarki: podgląd z GIPHY (mały, do siatki; {@code previewUrl} WEBP dla przeglądarki,
     * {@code previewGifUrl} GIF dla telefonu, bo Android bez dodatkowej konfiguracji nie animuje WEBP) i wymiary.
     */
    public record Gif(String id, String title, String previewUrl, String previewGifUrl, int width, int height) {
    }

    /**
     * Strona wyników GIF-ów: bez zapytania popularne. {@code configured} = false, gdy serwer nie ma klucza GIPHY;
     * {@code nextOffset} pusty, gdy nie ma kolejnej strony.
     */
    public record GifPage(boolean configured, List<Gif> items, Integer nextOffset) {
    }

    public record GroupRequest(@NotBlank(message = "Podaj nazwę grupy") @Size(max = 80) String name, UUID storeId,
            List<UUID> memberIds) {
    }

    /** Po wymianie albo usunięciu logo: {@code previousLogoId} do „Przywróć”. */
    public record LogoChange(Conversation conversation, UUID previousLogoId) {
    }

    /**
     * Panel informacji o rozmowie (jak w WhatsAppie). Grupa i czat sklepu: opis i członkowie; rozmowa dwóch osób:
     * profil drugiej osoby i wspólne grupy. {@code muted}: wyciszona rozmowa (przy rozmowie dwóch osób: osoba), do
     * {@code mutedUntil} (puste = na zawsze).
     */
    public record Info(Conversation conversation, String description, List<Member> members, MediaSummary media,
            Profile peer, List<CommonGroup> commonGroups, boolean muted, ChatTheme.Kind theme, Instant mutedUntil) {
    }

    public record Member(UUID id, String name, String avatarUrl, String rankName, boolean online, boolean me) {
    }

    /** Ile zdjęć i plików jest w rozmowie i kilka ostatnich zdjęć do podglądu. */
    public record MediaSummary(long images, long files, List<MediaItem> recent) {
    }

    public record MediaItem(Attachment attachment, UUID messageId, UUID authorId, String authorName,
            Instant createdAt) {
    }

    /** Wspólna grupa z drugą osobą: kilka imion członków jak w WhatsAppie. */
    public record CommonGroup(Conversation conversation, List<String> memberNames, int memberCount) {
    }

    /** Wiadomość znaleziona w rozmowie (albo we wszystkich rozmowach): fragment wokół szukanego tekstu. */
    public record SearchHit(UUID messageId, UUID authorId, String authorName, String preview, Instant createdAt,
            UUID conversationId) {
    }

    public record ThemeRequest(@NotNull ChatTheme.Kind theme) {
    }

    public record DescriptionRequest(@Size(max = 500, message = "Opis może mieć najwyżej 500 znaków")
            String description) {
    }

    public record RenameRequest(@NotBlank(message = "Podaj nazwę grupy") @Size(max = 80) String name) {
    }

    public record MembersRequest(@NotNull List<UUID> userIds) {
    }

    /**
     * {@code mentions}: {@code user:<id>}, {@code department:<id>}, {@code all}. {@code contactId}: wysyłany kontakt
     * (osoba z moich sklepów), wtedy treść może być pusta.
     */
    public record TextRequest(String body, List<String> mentions, UUID replyToId, UUID clientId, UUID contactId) {
    }

    public record DirectRequest(@NotNull UUID userId) {
    }
}
