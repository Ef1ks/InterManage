package com.intermanage.backend.chat.controller;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.Resource;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.chat.component.GiphyClient;
import com.intermanage.backend.chat.dto.ChatDtos;
import com.intermanage.backend.chat.service.ChatActionsService;
import com.intermanage.backend.chat.service.ChatNoticeService;
import com.intermanage.backend.chat.service.ChatService;
import com.intermanage.backend.chat.service.ChatSoundService;
import com.intermanage.backend.common.exception.ApiException;

import jakarta.validation.Valid;

/**
 * Czat firmowy: {@code /api/chat/**} dla każdego zalogowanego (rozmowy nie należą do jednego sklepu, dostęp sprawdza
 * {@link ChatService}), panel osób i lista do wyboru pod {@code /api/stores/{storeId}/chat}.
 */
@RestController
public class ChatController {

    private final ChatService service;
    private final GiphyClient giphy;
    private final ChatSoundService sounds;
    private final ChatActionsService actions;
    private final ChatNoticeService notices;

    public ChatController(ChatService service, GiphyClient giphy, ChatSoundService sounds,
            ChatActionsService actions, ChatNoticeService notices) {
        this.service = service;
        this.giphy = giphy;
        this.sounds = sounds;
        this.actions = actions;
        this.notices = notices;
    }

    /** GIF-y do wyboru w czacie (GIPHY): z zapytaniem wyniki, bez niego popularne. */
    @GetMapping("/api/chat/gifs")
    public ChatDtos.GifPage gifs(@RequestParam(required = false) String query,
            @RequestParam(defaultValue = "0") int offset) {
        try {
            return giphy.search(query, offset);
        } catch (GiphyClient.Unavailable e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        }
    }

    /** Wybrany GIF jako plik: przeglądarka dołącza go do wiadomości jak każde zdjęcie. */
    @GetMapping("/api/chat/gifs/{id}/file")
    public ResponseEntity<byte[]> gif(@PathVariable String id) {
        GiphyClient.GifFile file;
        try {
            file = giphy.download(id);
        } catch (IllegalArgumentException e) {
            throw ApiException.badRequest(e.getMessage());
        } catch (GiphyClient.Unavailable e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.IMAGE_GIF)
                .body(file.content());
    }

    @GetMapping("/api/chat/conversations")
    public List<ChatDtos.Conversation> conversations(@RequestParam(required = false) UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.conversations(principal.getId(), storeId);
    }

    @GetMapping("/api/chat/unread")
    public ChatDtos.Unread unread(@AuthenticationPrincipal AppUserPrincipal principal) {
        return service.unread(principal.getId());
    }

    @PostMapping("/api/chat/groups")
    @ResponseStatus(HttpStatus.CREATED)
    public ChatDtos.Conversation createGroup(@Valid @RequestBody ChatDtos.GroupRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.createGroup(principal.getId(), request);
    }

    @PutMapping("/api/chat/conversations/{id}/name")
    public ChatDtos.Conversation rename(@PathVariable UUID id, @Valid @RequestBody ChatDtos.RenameRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.rename(principal.getId(), id, request);
    }

    /** Panel informacji o rozmowie: opis i członkowie albo profil drugiej osoby i wspólne grupy, multimedia. */
    @GetMapping("/api/chat/conversations/{id}/info")
    public ChatDtos.Info info(@PathVariable UUID id, @RequestParam(required = false) UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.info(principal.getId(), id, storeId);
    }

    @PutMapping("/api/chat/conversations/{id}/description")
    public ChatDtos.Info describe(@PathVariable UUID id, @Valid @RequestBody ChatDtos.DescriptionRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.describe(principal.getId(), id, request);
    }

    /** Motyw czatu (tło rozmowy) konta; odpowiedź = zapisany motyw. */
    @PutMapping("/api/chat/conversations/{id}/theme")
    public ChatDtos.ThemeRequest theme(@PathVariable UUID id, @Valid @RequestBody ChatDtos.ThemeRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return new ChatDtos.ThemeRequest(service.setTheme(principal.getId(), id, request.theme()));
    }

    @GetMapping("/api/chat/conversations/{id}/media")
    public List<ChatDtos.MediaItem> media(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.media(principal.getId(), id);
    }

    @GetMapping("/api/chat/conversations/{id}/search")
    public List<ChatDtos.SearchHit> search(@PathVariable UUID id, @RequestParam String query,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.search(principal.getId(), id, query);
    }

    /** Szukanie we wszystkich moich rozmowach. */
    @GetMapping("/api/chat/search")
    public List<ChatDtos.SearchHit> searchAll(@RequestParam String query,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.searchAll(principal.getId(), query);
    }

    /** Układ mojej listy: przypięta, w archiwum, oznaczona jako nieprzeczytana (puste pole = bez zmiany). */
    @PutMapping("/api/chat/conversations/{id}/state")
    public ChatDtos.Conversation state(@PathVariable UUID id, @RequestBody ChatDtos.StateRequest request,
            @RequestParam(required = false) UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return actions.changeState(principal.getId(), id, request, storeId);
    }

    /** Kto pisze w grupie albo czacie sklepu: wszyscy albo tylko zarządzający czatem. */
    @PutMapping("/api/chat/conversations/{id}/posting")
    public ChatDtos.Conversation posting(@PathVariable UUID id, @RequestBody ChatDtos.PostingRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return actions.restrictPosting(principal.getId(), id, request.adminsOnly());
    }

    @PostMapping("/api/chat/conversations/{id}/leave")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void leave(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        actions.leave(principal.getId(), id);
    }

    /** „Przywróć” po opuszczeniu grupy (tylko kto sam wyszedł, w ciągu doby). */
    @PostMapping("/api/chat/conversations/{id}/rejoin")
    public ChatDtos.Conversation rejoin(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        return actions.rejoin(principal.getId(), id);
    }

    @PostMapping("/api/chat/conversations/{id}/polls")
    @ResponseStatus(HttpStatus.CREATED)
    public ChatDtos.Message poll(@PathVariable UUID id, @Valid @RequestBody ChatDtos.PollRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return actions.createPoll(principal.getId(), id, request);
    }

    /** Moje odpowiedzi w ankiecie (zastępują poprzednie, pusta lista zdejmuje głos). */
    @PostMapping("/api/chat/messages/{id}/votes")
    public ChatDtos.Message vote(@PathVariable UUID id, @Valid @RequestBody ChatDtos.VoteRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return actions.vote(principal.getId(), id, request);
    }

    /** Zmiana treści przez autora, do 15 minut po wysłaniu. */
    @PutMapping("/api/chat/messages/{id}")
    public ChatDtos.Message edit(@PathVariable UUID id, @Valid @RequestBody ChatDtos.EditRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return actions.edit(principal.getId(), id, request);
    }

    /** Przekazanie wiadomości do innych rozmów. */
    @PostMapping("/api/chat/forward")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void forward(@Valid @RequestBody ChatDtos.ForwardRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        actions.forward(principal.getId(), request);
    }

    @GetMapping("/api/chat/starred")
    public List<ChatDtos.Starred> starred(@AuthenticationPrincipal AppUserPrincipal principal) {
        return actions.starred(principal.getId());
    }

    @PutMapping("/api/chat/starred")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void star(@Valid @RequestBody ChatDtos.StarRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        actions.star(principal.getId(), request);
    }

    /** „Usuń u mnie”: wiadomości znikają tylko mnie. */
    @PostMapping("/api/chat/hidden")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void hide(@Valid @RequestBody ChatDtos.MessagesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        actions.hide(principal.getId(), request.messageIds());
    }

    @PostMapping("/api/chat/hidden/restore")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unhide(@Valid @RequestBody ChatDtos.MessagesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        actions.unhide(principal.getId(), request.messageIds());
    }

    /** „Oznacz jako zrobione” przy wiadomości od aplikacji (makro, które stanęło) i cofnięcie. */
    @PutMapping("/api/chat/messages/{id}/notice")
    public ChatDtos.Message finishNotice(@PathVariable UUID id, @RequestBody ChatDtos.NoticeRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return notices.finish(principal.getId(), id, request.done());
    }

    /** Przypięcie wiadomości u góry rozmowy dla wszystkich (24 godziny, 7 albo 30 dni). */
    @PutMapping("/api/chat/messages/{id}/pin")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void pin(@PathVariable UUID id, @RequestBody ChatDtos.PinRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        actions.pin(principal.getId(), id, request);
    }

    @DeleteMapping("/api/chat/messages/{id}/pin")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void unpin(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        actions.unpin(principal.getId(), id);
    }

    /** Logo czatu sklepu albo grupy (JPG, PNG, WEBP do 2 MB); zmienia zarządzający czatem. */
    @PutMapping(path = "/api/chat/conversations/{id}/logo", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ChatDtos.LogoChange setLogo(@PathVariable UUID id, @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.setLogo(principal.getId(), id, file);
    }

    @DeleteMapping("/api/chat/conversations/{id}/logo")
    public ChatDtos.LogoChange removeLogo(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.removeLogo(principal.getId(), id);
    }

    @PostMapping("/api/chat/conversations/{id}/logo/{logoId}/restore")
    public ChatDtos.Conversation restoreLogo(@PathVariable UUID id, @PathVariable UUID logoId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.restoreLogo(principal.getId(), id, logoId);
    }

    /** Logo dla każdego, kto widzi rozmowę; adres zmienia się z każdym nowym logo, więc może leżeć w pamięci. */
    @GetMapping("/api/chat/conversations/{id}/logo/{logoId}")
    public ResponseEntity<byte[]> logo(@PathVariable UUID id, @PathVariable UUID logoId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        ChatService.StoredFile file = service.logo(principal.getId(), id, logoId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=31536000, immutable")
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }

    @PutMapping("/api/chat/conversations/{id}/members")
    public ChatDtos.Conversation setMembers(@PathVariable UUID id, @Valid @RequestBody ChatDtos.MembersRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.setMembers(principal.getId(), id, request);
    }

    @PostMapping("/api/chat/direct")
    public ChatDtos.Conversation direct(@Valid @RequestBody ChatDtos.DirectRequest request,
            @RequestParam(required = false) UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.direct(principal.getId(), request.userId(), storeId);
    }

    @GetMapping("/api/chat/conversations/{id}/messages")
    public ChatDtos.Thread thread(@PathVariable UUID id, @RequestParam(required = false) Instant before,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.thread(principal.getId(), id, before);
    }

    /**
     * Multipart: {@code body}, {@code files} (razem do 10 MB, najwyżej 10) i {@code mentions} ({@code user:<id>},
     * {@code department:<id>}, {@code all}, powtarzane), {@code contactId} = wysyłany kontakt (karta osoby).
     * {@code voice=true}: jedyny plik to nagranie głosowe, z {@code durationMs} i {@code waveform}.
     */
    @PostMapping(path = "/api/chat/conversations/{id}/messages", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ChatDtos.Message send(@PathVariable UUID id, @RequestParam(required = false) String body,
            @RequestParam(name = "files", required = false) List<MultipartFile> files,
            @RequestParam(name = "mentions", required = false) List<String> mentions,
            @RequestParam(required = false) UUID replyToId, @RequestParam(required = false) UUID clientId,
            @RequestParam(required = false) UUID contactId, @RequestParam(defaultValue = "false") boolean voice,
            @RequestParam(required = false) Integer durationMs, @RequestParam(required = false) String waveform,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.send(principal.getId(), id, body, files, mentions, replyToId, clientId, contactId,
                voice ? new ChatService.Voice(durationMs, waveform) : null);
    }

    /** Sam tekst jako JSON {@code {body}} (aplikacja mobilna). */
    @PostMapping(path = "/api/chat/conversations/{id}/messages", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    public ChatDtos.Message sendText(@PathVariable UUID id, @RequestBody ChatDtos.TextRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.send(principal.getId(), id, request.body(), List.of(), request.mentions(), request.replyToId(),
                request.clientId(), request.contactId());
    }

    /** Ustawienia czatu konta: potwierdzenia odczytu, dźwięk i wyciszone osoby i rozmowy. */
    @GetMapping("/api/chat/settings")
    public ChatDtos.Settings settings(@AuthenticationPrincipal AppUserPrincipal principal) {
        return service.settings(principal.getId());
    }

    @PutMapping("/api/chat/settings")
    public ChatDtos.Settings saveSettings(@Valid @RequestBody ChatDtos.SettingsRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.saveSettings(principal.getId(), request);
    }

    /** Własny dźwięk nowej wiadomości (MP3, WAV, OGG, M4A do 1 MB); wgranie go wybiera. */
    @PutMapping(path = "/api/chat/settings/sound", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ChatDtos.SoundChange uploadSound(@RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return sounds.upload(principal.getId(), file);
    }

    @DeleteMapping("/api/chat/settings/sound")
    public ChatDtos.SoundChange removeSound(@AuthenticationPrincipal AppUserPrincipal principal) {
        return sounds.remove(principal.getId());
    }

    @PostMapping("/api/chat/settings/sound/{soundId}/restore")
    public ChatDtos.Settings restoreSound(@PathVariable UUID soundId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return sounds.restore(principal.getId(), soundId);
    }

    /** Tylko własny; adres zmienia się z każdym plikiem, więc może leżeć w pamięci przeglądarki. */
    @GetMapping("/api/chat/settings/sound/{soundId}")
    public ResponseEntity<byte[]> sound(@PathVariable UUID soundId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        ChatService.StoredFile file = sounds.file(principal.getId(), soundId);
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=31536000, immutable")
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(file.content());
    }

    /** Profil osoby z moich sklepów; {@code storeId} = bieżący sklep (ranga z niego). */
    @GetMapping("/api/chat/profiles/{userId}")
    public ChatDtos.Profile profile(@PathVariable UUID userId, @RequestParam(required = false) UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.profile(principal.getId(), userId, storeId);
    }

    @PutMapping("/api/chat/profile")
    public ChatDtos.Profile saveProfile(@Valid @RequestBody ChatDtos.ProfileRequest request,
            @RequestParam(required = false) UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.saveProfile(principal.getId(), request, storeId);
    }

    @PutMapping("/api/chat/mutes/users/{userId}")
    public ChatDtos.Settings muteUser(@PathVariable UUID userId, @RequestBody ChatDtos.MuteRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.muteUser(principal.getId(), userId, request);
    }

    @PutMapping("/api/chat/mutes/conversations/{conversationId}")
    public ChatDtos.Settings muteConversation(@PathVariable UUID conversationId,
            @RequestBody ChatDtos.MuteRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.muteConversation(principal.getId(), conversationId, request);
    }

    @PostMapping("/api/chat/conversations/{id}/read")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void read(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        service.markRead(principal.getId(), id);
    }

    @PostMapping("/api/chat/conversations/{id}/typing")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void typing(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        service.typing(principal.getId(), id);
    }

    @PostMapping("/api/chat/messages/{id}/retract")
    public ChatDtos.Message retract(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.retract(principal.getId(), id);
    }

    /** Reakcja emotką: ta sama emotka drugi raz zdejmuje reakcję. */
    @PostMapping("/api/chat/messages/{id}/reactions")
    public ChatDtos.Message react(@PathVariable UUID id, @Valid @RequestBody ChatDtos.ReactionRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.react(principal.getId(), id, request.emoji());
    }

    @PostMapping("/api/chat/messages/{id}/restore")
    public ChatDtos.Message restore(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.restore(principal.getId(), id);
    }

    /** Plik zawsze do pobrania ({@code attachment}, {@code nosniff}): treść od użytkownika nie otwiera się w aplikacji. */
    @GetMapping("/api/chat/attachments/{id}")
    public ResponseEntity<byte[]> attachment(@PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        ChatService.StoredFile file = service.attachment(principal.getId(), id, false);
        if (file.redirectUrl() != null) {
            return redirect(file.redirectUrl());
        }
        MediaType type;
        try {
            type = MediaType.parseMediaType(file.contentType());
        } catch (RuntimeException e) {
            type = MediaType.APPLICATION_OCTET_STREAM;
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                        .filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(type)
                .body(file.content());
    }

    /**
     * Zdjęcie, film albo głosówka do pokazania w rozmowie: z prywatnego R2 przekierowanie na podpisany adres, z bazy
     * sama treść. Tylko typy rozpoznane po bajtach i z {@code nosniff}, więc nic innego się nie wykona. {@link Resource}
     * daje odpowiedź na {@code Range}: bez tego Safari i iPhone nie odtworzą dźwięku ani filmu.
     */
    @GetMapping("/api/chat/attachments/{id}/view")
    public ResponseEntity<Resource> view(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        ChatService.StoredFile file = service.attachment(principal.getId(), id, true);
        if (file.redirectUrl() != null) {
            return redirect(file.redirectUrl());
        }
        return ResponseEntity.ok()
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .header("X-Content-Type-Options", "nosniff")
                .contentType(MediaType.parseMediaType(file.contentType()))
                .body(new ByteArrayResource(file.content()));
    }

    /** Przekierowanie na podpisany adres; przeglądarka trzyma je krócej, niż adres jest ważny. */
    private static <T> ResponseEntity<T> redirect(String url) {
        return ResponseEntity.status(HttpStatus.FOUND)
                .header(HttpHeaders.LOCATION, url)
                .header(HttpHeaders.CACHE_CONTROL,
                        "private, max-age=" + (ChatService.IMAGE_URL_VALIDITY.toSeconds() - 60))
                .build();
    }

    /** Przeglądarka i telefon zgłaszają się co minutę, gdy ktoś z nich korzysta („online” i „ostatnio …”). */
    @PostMapping("/api/chat/presence")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void presence(@AuthenticationPrincipal AppUserPrincipal principal) {
        service.touchPresence(principal.getId());
    }

    @GetMapping("/api/stores/{storeId}/chat/people")
    @PreAuthorize(Access.STORE)
    public ChatDtos.People people(@PathVariable UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        // Godziny zmian i odbić to dane Czasu pracy: bez dostępu do niego panel mówi tylko, kto jest w pracy.
        return service.people(storeId, principal.administers() || principal.has("STAFF_TIME:VIEW"));
    }

    /** Osoby do nowej rozmowy albo grupy: ze sklepu albo ({@code company=true}) ze wszystkich moich sklepów. */
    @GetMapping("/api/stores/{storeId}/chat/candidates")
    @PreAuthorize(Access.STORE)
    public List<ChatDtos.Person> candidates(@PathVariable UUID storeId,
            @RequestParam(defaultValue = "false") boolean company,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.candidates(principal.getId(), storeId, company);
    }
}
