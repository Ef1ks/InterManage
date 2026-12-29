package com.intermanage.backend.agent.controller;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.agent.dto.AgentFeatureResponse;
import com.intermanage.backend.agent.dto.AgentMacroComputerResponse;
import com.intermanage.backend.agent.dto.AgentStatusResponse;
import com.intermanage.backend.agent.dto.RemoteHelpResponse;
import com.intermanage.backend.agent.dto.StoreAgentsResponse;
import com.intermanage.backend.agent.entity.AgentFeature;
import com.intermanage.backend.agent.entity.AgentMacroKind;
import com.intermanage.backend.agent.service.AgentRemoteHelpService;
import com.intermanage.backend.agent.service.StoreAgentFeatureService;
import com.intermanage.backend.agent.service.StoreAgentMacroComputerService;
import com.intermanage.backend.agent.service.StoreAgentService;
import com.intermanage.backend.auth.security.Access;
import com.intermanage.backend.auth.security.AppUserPrincipal;

/**
 * Agenci sklepu w Ustawieniach sklepu ({@code STORE_AGENT}): podgląd widzi listę i wybiera preferowanego agenta, edycja
 * dodaje, usuwa i wyłącza na jakiś czas agentów (klucz daje zapis plików w folderach sklepu) i przełącza pracę przez agenta.
 * Stan agenta ({@code /status}) widzi każdy z dostępem do sklepu, bo od niego zależy, którędy idzie zapis.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/agents")
public class StoreAgentController {

    private static final String VIEW = "hasAuthority('STORE_AGENT:VIEW') and " + Access.STORE;
    private static final String EDIT = "hasAuthority('STORE_AGENT:EDIT') and " + Access.STORE;
    private static final String FEATURES = "hasAuthority('DATA_ENTRY:EDIT') and " + Access.STORE;

    private final StoreAgentService service;
    private final StoreAgentFeatureService features;
    private final StoreAgentMacroComputerService macroComputers;

    private final AgentRemoteHelpService remoteHelp;

    public StoreAgentController(StoreAgentService service, StoreAgentFeatureService features,
            StoreAgentMacroComputerService macroComputers, AgentRemoteHelpService remoteHelp) {
        this.service = service;
        this.macroComputers = macroComputers;
        this.features = features;
        this.remoteHelp = remoteHelp;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public StoreAgentsResponse list(@PathVariable UUID storeId) {
        return service.list(storeId);
    }

    /** Nowy agent: klucz jest w odpowiedzi tylko ten jeden raz. */
    @PostMapping
    @PreAuthorize(EDIT)
    public StoreAgentsResponse add(@PathVariable UUID storeId, @RequestBody Map<String, String> body,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.add(storeId, body.get("name"), principal.getId());
    }

    @DeleteMapping("/{agentId}")
    @PreAuthorize(EDIT)
    public StoreAgentsResponse remove(@PathVariable UUID storeId, @PathVariable UUID agentId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.remove(storeId, agentId, principal.getId());
    }

    @PostMapping("/{agentId}/restore")
    @PreAuthorize(EDIT)
    public StoreAgentsResponse restore(@PathVariable UUID storeId, @PathVariable UUID agentId) {
        return service.restore(storeId, agentId);
    }

    /** Agent preferowany na głównego, najwyżej jeden w sklepie (pilnuje folderów i aktualizuje dane z Mercalys). */
    @PutMapping("/{agentId}/preferred")
    @PreAuthorize(VIEW)
    public StoreAgentsResponse preferred(@PathVariable UUID storeId, @PathVariable UUID agentId,
            @RequestBody Map<String, Boolean> body) {
        return service.setPreferred(storeId, agentId, Boolean.TRUE.equals(body.get("preferred")));
    }

    /** Wyłącza komputer na jakiś czas (bez plików, makr i roli głównego agenta) albo włącza go z powrotem. */
    @PutMapping("/{agentId}/paused")
    @PreAuthorize(EDIT)
    public StoreAgentsResponse paused(@PathVariable UUID storeId, @PathVariable UUID agentId,
            @RequestBody Map<String, Boolean> body, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.setPaused(storeId, agentId, Boolean.TRUE.equals(body.get("paused")), principal.getId());
    }

    /** Powolny komputer (np. maszyna wirtualna): makra czekają na nim dłużej na okna, strony i pliki. */
    @PutMapping("/{agentId}/slow")
    @PreAuthorize(EDIT)
    public StoreAgentsResponse slow(@PathVariable UUID storeId, @PathVariable UUID agentId,
            @RequestBody Map<String, Boolean> body) {
        return service.setSlow(storeId, agentId, Boolean.TRUE.equals(body.get("slow")));
    }

    /**
     * „Połącz zdalnie”: komputer sklepu uruchamia IntermanageDesk (przez AutoJob), a odpowiedź daje jego ID. Tylko
     * edycja agentów, bo to dostęp do ekranu komputera w sklepie.
     */
    @PostMapping("/{agentId}/remote-help")
    @PreAuthorize(EDIT)
    public RemoteHelpResponse remoteHelp(@PathVariable UUID storeId, @PathVariable UUID agentId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return remoteHelp.start(storeId, agentId, principal.getUsername());
    }

    /** Praca z folderami przez agenta ({@code true}) albo jak dotąd przez przeglądarkę. */
    @PutMapping("/settings")
    @PreAuthorize(EDIT)
    public StoreAgentsResponse settings(@PathVariable UUID storeId, @RequestBody Map<String, Boolean> body,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.setEnabled(storeId, Boolean.TRUE.equals(body.get("enabled")), principal.getId());
    }

    /** Co agent robi w sklepie, każda funkcja osobno; przełącza każdy z edycją wprowadzania danych. */
    @GetMapping("/features")
    @PreAuthorize(FEATURES)
    public List<AgentFeatureResponse> features(@PathVariable UUID storeId) {
        return features.list(storeId);
    }

    @PutMapping("/features/{feature}")
    @PreAuthorize(FEATURES)
    public List<AgentFeatureResponse> feature(@PathVariable UUID storeId, @PathVariable AgentFeature feature,
            @RequestBody Map<String, Boolean> body, @AuthenticationPrincipal AppUserPrincipal principal) {
        return features.set(storeId, feature, Boolean.TRUE.equals(body.get("enabled")), principal.getId());
    }

    /** Komputer wybrany dla każdego rodzaju makra (wybiera go każdy, kto wybiera preferowanego). */
    @GetMapping("/macro-computers")
    @PreAuthorize(VIEW)
    public List<AgentMacroComputerResponse> macroComputers(@PathVariable UUID storeId) {
        return macroComputers.list(storeId);
    }

    /** {@code agentId} pusty: komputer wybiera serwer (najpierw preferowany). */
    @PutMapping("/macro-computers/{kind}")
    @PreAuthorize(VIEW)
    public List<AgentMacroComputerResponse> macroComputer(@PathVariable UUID storeId, @PathVariable AgentMacroKind kind,
            @RequestBody Map<String, UUID> body, @AuthenticationPrincipal AppUserPrincipal principal) {
        return macroComputers.set(storeId, kind, body.get("agentId"), principal.getId());
    }

    @GetMapping("/status")
    @PreAuthorize(Access.STORE)
    public AgentStatusResponse status(@PathVariable UUID storeId) {
        return service.status(storeId);
    }
}
