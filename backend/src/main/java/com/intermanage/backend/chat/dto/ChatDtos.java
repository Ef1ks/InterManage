package com.intermanage.backend.chat.dto;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.chat.entity.ChatAttachmentKind;
import com.intermanage.backend.chat.entity.ChatKind;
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
     * rozmowa z osobą z tego sklepu), reszta stoi niżej, w czatach niezależnych od sklepu.
     */
    public record Conversation(UUID id, ChatKind kind, UUID storeId, String storeNumber, String storeName, String name,
            Person peer, int memberCount, LastMessage lastMessage, Instant lastMessageAt, long unread,
            long unreadMentions, boolean local, boolean canManage, boolean canEdit, String logoUrl) {
    }

    /**
     * Podgląd ostatniej wiadomości; cofnięta bez treści. {@code imageCount} i {@code gifCount} (część zdjęć) do podpisu
     * „Zdjęcie” / „GIF” zamiast „plik” na liście rozmów.
     */
    public record LastMessage(UUID authorId, String authorName, String preview, int attachmentCount,
            boolean retracted, Instant createdAt, int imageCount, int gifCount) {
    }

    /**
     * Załącznik. Zdjęcie ({@code IMAGE}) ma wymiary (miejsce na nie przed wczytaniem) i {@code expiresAt}: po tej
     * chwili zostaje sama informacja „Zdjęcie wygasło”.
     */
    public record Attachment(UUID id, ChatAttachmentKind kind, String fileName, String contentType, long sizeBytes,
            Integer width, Integer height, Instant expiresAt) {
    }

    /**
     * Wiadomość. {@code contact}: wysłana karta osoby (odbiorca może do niej napisać, patrz {@code ChatService.reachable}).
     * Cofnięta: inni dostają {@code body} puste i bez załączników („Wiadomość cofnięta”), moderator
     * (zarządzający czatem) treść, którą pokazuje na szaro.
     */
    public record Message(UUID id, UUID authorId, String authorName, String authorAvatarUrl, String body,
            Instant createdAt, boolean retracted, Instant retractedAt, String retractedByName,
            List<Attachment> attachments, List<Mention> mentions, boolean mentionsMe, boolean canRetract,
            boolean canRestore, Reply replyTo, UUID clientId, List<Reaction> reactions, Person contact) {
    }

    /** Reakcja emotką pod wiadomością: ile osób, czy jest wśród nich bieżące konto i kto (do podpowiedzi). */
    public record Reaction(String emoji, int count, boolean mine, List<String> names) {
    }

    public record ReactionRequest(@NotBlank(message = "Wybierz emotkę") String emoji) {
    }

    /**
     * Wiadomość, na którą ktoś odpowiada: podgląd nad odpowiedzią. Cofnięta bez treści (moderator też widzi tu tylko
     * „Wiadomość cofnięta”, treść ma w samej wiadomości).
     */
    public record Reply(UUID id, UUID authorId, String authorName, String preview, int attachmentCount,
            boolean retracted) {
    }

    /** Ustawienia czatu konta z wyciszonymi osobami i rozmowami. */
    public record Settings(boolean readReceipts, ChatUserSettings.Sound sound, ChatUserSettings.Tone tone,
            CustomSound customSound, List<Person> mutedUsers,
            List<UUID> mutedConversations) {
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

    public record MuteRequest(boolean muted) {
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

    /** Rozmowa z porcją wiadomości (od najstarszej w porcji), członkami, odczytami i tym, kto teraz pisze. */
    public record Thread(Conversation conversation, List<Person> members, boolean moderator, List<Message> messages,
            boolean hasMore, List<Read> reads, List<Person> typing, List<MentionDepartment> departments,
            boolean canMentionAll, ChatTheme.Kind theme) {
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
     * profil drugiej osoby i wspólne grupy. {@code muted}: wyciszona rozmowa (przy rozmowie dwóch osób: osoba).
     */
    public record Info(Conversation conversation, String description, List<Member> members, MediaSummary media,
            Profile peer, List<CommonGroup> commonGroups, boolean muted, ChatTheme.Kind theme) {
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

    /** Wiadomość znaleziona w rozmowie: fragment wokół szukanego tekstu. */
    public record SearchHit(UUID messageId, UUID authorId, String authorName, String preview, Instant createdAt) {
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
