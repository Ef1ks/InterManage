package com.intermanage.backend.assistant.controller;

import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.assistant.dto.AssistantAskRequest;
import com.intermanage.backend.assistant.dto.AssistantConversationResponse;
import com.intermanage.backend.assistant.dto.AssistantConversationSummary;
import com.intermanage.backend.assistant.dto.AssistantReply;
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

    public AssistantController(AssistantService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public AssistantStatus status(@PathVariable UUID storeId, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.status(storeId, principal.getId());
    }

    @GetMapping("/conversations/{conversationId}")
    @PreAuthorize(VIEW)
    public AssistantConversationResponse conversation(@PathVariable UUID storeId, @PathVariable UUID conversationId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.conversation(storeId, principal.getId(), conversationId);
    }

    @PostMapping("/ask")
    @PreAuthorize(VIEW)
    public AssistantReply ask(@PathVariable UUID storeId, @Valid @RequestBody AssistantAskRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.ask(storeId, principal, request);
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
