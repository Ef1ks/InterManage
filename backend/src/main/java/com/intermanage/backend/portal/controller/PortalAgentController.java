package com.intermanage.backend.portal.controller;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.agent.controller.StoreAgentApiController;
import com.intermanage.backend.agent.service.StoreAgentService;
import com.intermanage.backend.common.component.CompressedUploads;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.portal.dto.PortalApi;
import com.intermanage.backend.portal.service.PortalService;

import jakarta.validation.Valid;

/**
 * Strony WWW portalu przez agenta sklepu (agent od 1.20.0), z kluczem agenta jak reszta {@code /api/store-agent/**}.
 *
 * <pre>
 * POST /api/store-agent/portal/next                  {task} albo {task: null}: tylko główny agent, jedno naraz w sklepie
 * POST /api/store-agent/portal/tasks/{id}/page       multipart url, page (HTML, .gz) → {steps}
 * POST /api/store-agent/portal/tasks/{id}/file       multipart key, file (.gz) → 204
 * POST /api/store-agent/portal/tasks/{id}/finish     {ok, message}
 * </pre>
 */
@RestController
@RequestMapping("/api/store-agent/portal")
public class PortalAgentController {

    private static final String BEARER = "Bearer ";
    /** Strona portalu ma ok. 90 KB; z zapasem. */
    private static final long MAX_PAGE_BYTES = 5L * 1024 * 1024;

    private final StoreAgentService agents;
    private final PortalService portal;

    public PortalAgentController(StoreAgentService agents, PortalService portal) {
        this.agents = agents;
        this.portal = portal;
    }

    @PostMapping("/next")
    public PortalApi.Next next(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false)
    String authorization) {
        return portal.next(agent(authorization));
    }

    @PostMapping(value = "/tasks/{id}/page", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public PortalApi.Steps page(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false)
    String authorization, @PathVariable UUID id, @RequestParam("url") String url,
            @RequestParam("page") MultipartFile page) {
        StoreAgentService.AgentContext agent = agent(authorization);
        String html;
        try {
            html = new String(CompressedUploads.unpacked(page, MAX_PAGE_BYTES).getBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw ApiException.badRequest("Nie udało się odczytać strony");
        }
        return portal.page(agent, id, url, html);
    }

    @PostMapping(value = "/tasks/{id}/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void file(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable UUID id, @RequestParam("key") String key, @RequestParam("file") MultipartFile file) {
        portal.file(agent(authorization), id, key, file);
    }

    @PostMapping("/tasks/{id}/finish")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void finish(@RequestHeader(value = HttpHeaders.AUTHORIZATION, required = false) String authorization,
            @PathVariable UUID id, @Valid @RequestBody PortalApi.Finish request) {
        portal.finish(agent(authorization), id, request);
    }

    private StoreAgentService.AgentContext agent(String authorization) {
        StoreAgentService.AgentContext agent = agents.authenticate(authorization != null
                && authorization.startsWith(BEARER) ? authorization.substring(BEARER.length()) : null);
        if (RequestContextHolder.getRequestAttributes() instanceof ServletRequestAttributes attributes
                && attributes.getResponse() != null) {
            attributes.getResponse().setHeader(StoreAgentApiController.LEADER_HEADER, String.valueOf(agent.leader()));
        }
        return agent;
    }
}
