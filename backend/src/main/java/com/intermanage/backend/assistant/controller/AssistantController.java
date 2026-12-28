package com.intermanage.backend.assistant.controller;

import java.nio.charset.StandardCharsets;

import java.util.List;
import java.util.UUID;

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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.assistant.component.AssistantPhotos;
import com.intermanage.backend.assistant.component.AssistantQuestionRuns;
import com.intermanage.backend.assistant.dto.AssistantAnsweredRequest;
import com.intermanage.backend.assistant.dto.AssistantAskRequest;
import com.intermanage.backend.assistant.dto.AssistantConversationResponse;
import com.intermanage.backend.assistant.dto.AssistantConversationSummary;
import com.intermanage.backend.assistant.dto.AssistantQuestionState;
import com.intermanage.backend.assistant.dto.AssistantQuickReply;
import com.intermanage.backend.assistant.dto.AssistantQuickRequest;
import com.intermanage.backend.assistant.dto.AssistantReply;
import com.intermanage.backend.assistant.dto.AssistantReportView;
import com.intermanage.backend.assistant.dto.AssistantStatus;
import com.intermanage.backend.assistant.service.AssistantService;
import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;

import jakarta.validation.Valid;

/**
 * Asystent AI sklepu ({@code ASSISTANT}): rozmowy osoby i pytania. Rozmowy są prywatne (każdy widzi tylko swoje), więc
 * wystarczy VIEW. Dane w odpowiedziach model dostaje tylko z narzędzi, do których osoba ma uprawnienia w tym sklepie.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/assistant")
public class AssistantController {

    private static final String VIEW = "hasAuthority('ASSISTANT:VIEW') and " + Access.STORE;

    private final AssistantService service;
    private final AssistantQuestionRuns runs;

    public AssistantController(AssistantService service, AssistantQuestionRuns runs) {
        this.service = service;
        this.runs = runs;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public AssistantStatus status(@PathVariable UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.status(storeId, principal);
    }

    @GetMapping("/conversations/{conversationId}")
    @PreAuthorize(VIEW)
    public AssistantConversationResponse conversation(@PathVariable UUID storeId, @PathVariable UUID conversationId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.conversation(storeId, principal.getId(), conversationId);
    }

    @PostMapping(value = "/ask", consumes = MediaType.APPLICATION_JSON_VALUE)
    @PreAuthorize(VIEW)
    public AssistantReply ask(@PathVariable UUID storeId, @Valid @RequestBody AssistantAskRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return runs.run(storeId, principal.getId(), request.requestId(), request.question(), request.conversationId(),
                () -> service.ask(storeId, principal, request.question(), request.conversationId(), List.of()));
    }

    /** Pytanie ze zdjęciami i plikami (PDF, Excel, Word, CSV…); sam plik bez tekstu też jest pytaniem. */
    @PostMapping(value = "/ask", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize(VIEW)
    public AssistantReply askWithPhotos(@PathVariable UUID storeId, @RequestParam("files") List<MultipartFile> files,
            @RequestParam(defaultValue = "") String question, @RequestParam(required = false) UUID conversationId,
            @RequestParam(required = false) UUID requestId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return runs.run(storeId, principal.getId(), requestId, question, conversationId,
                () -> service.ask(storeId, principal, question, conversationId, files));
    }

    /** Własne pytania wysłane z numerem: telefon po zgaszeniu ekranu odbiera tu wynik. */
    @GetMapping("/questions")
    @PreAuthorize(VIEW)
    public List<AssistantQuestionState> questions(@PathVariable UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return runs.of(storeId, principal.getId());
    }

    /**
     * Szybkie polecenie z kodem artykułu, bez pytania modelu. Tylko odczyt i propozycja we własnej rozmowie, więc
     * wystarcza VIEW; które polecenia ma osoba, sprawdza serwis, a zatwierdzenie propozycji ma własne uprawnienie.
     */
    @PostMapping("/quick")
    @PreAuthorize(VIEW)
    public AssistantQuickReply quick(@PathVariable UUID storeId, @Valid @RequestBody AssistantQuickRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.quick(storeId, principal, request);
    }

    /** „Nie” na pytanie nad polem tekstu (też cofnięcie); dotyczy własnej rozmowy, więc wystarcza VIEW. */
    @PutMapping("/conversations/{conversationId}/messages/{messageId}/answered")
    @PreAuthorize(VIEW)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void answered(@PathVariable UUID storeId, @PathVariable UUID conversationId, @PathVariable UUID messageId,
            @Valid @RequestBody AssistantAnsweredRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.answered(storeId, principal.getId(), conversationId, messageId, request);
    }

    /** Raport z odpowiedzi policzony teraz, jako tabela do aplikacji mobilnej ({@code index}: który przy odpowiedzi). */
    @GetMapping("/conversations/{conversationId}/messages/{messageId}/reports/{index}")
    @PreAuthorize("hasAuthority('SALES:VIEW') and " + VIEW)
    public AssistantReportView report(@PathVariable UUID storeId, @PathVariable UUID conversationId,
            @PathVariable UUID messageId, @PathVariable int index,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.report(storeId, principal.getId(), conversationId, messageId, index);
    }

    /** Zdjęcie albo plik z własnej rozmowy: z prywatnego R2 przekierowanie na podpisany adres, z bazy sam obraz. */
    @GetMapping("/photos/{photoId}")
    @PreAuthorize(VIEW)
    public ResponseEntity<byte[]> photo(@PathVariable UUID storeId, @PathVariable UUID photoId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        AssistantPhotos.Stored photo = service.photo(storeId, principal.getId(), photoId);
        if (photo.redirectUrl() != null) {
            return ResponseEntity.status(HttpStatus.FOUND).header(HttpHeaders.LOCATION, photo.redirectUrl())
                    .header(HttpHeaders.CACHE_CONTROL, "private, max-age=600").build();
        }
        ResponseEntity.BodyBuilder response = ResponseEntity.ok();
        if (photo.downloadName() != null) {
            response.header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.attachment()
                    .filename(photo.downloadName(), StandardCharsets.UTF_8).build().toString());
        }
        return response.header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, max-age=3600")
                .contentType(MediaType.parseMediaType(photo.contentType())).body(photo.content());
    }

    @DeleteMapping("/conversations/{conversationId}")
    @PreAuthorize(VIEW)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void delete(@PathVariable UUID storeId, @PathVariable UUID conversationId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.delete(storeId, principal.getId(), conversationId);
    }

    @PostMapping("/conversations/{conversationId}/restore")
    @PreAuthorize(VIEW)
    public AssistantConversationSummary restore(@PathVariable UUID storeId, @PathVariable UUID conversationId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.restore(storeId, principal.getId(), conversationId);
    }
}
