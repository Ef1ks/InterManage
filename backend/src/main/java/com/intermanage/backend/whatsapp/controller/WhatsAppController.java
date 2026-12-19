package com.intermanage.backend.whatsapp.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.intake.service.DeliveryIntakeService;
import com.intermanage.backend.whatsapp.dto.WhatsAppGroup;
import com.intermanage.backend.whatsapp.dto.WhatsAppSettingsRequest;
import com.intermanage.backend.whatsapp.dto.WhatsAppStatusResponse;
import com.intermanage.backend.whatsapp.service.WhatsAppService;

import jakarta.validation.Valid;

/**
 * Powiadomienia o dostawach na WhatsApp. Całość wymaga EDIT, także odczyt: kod QR i lista grup należą do konfiguracji
 * połączenia (kto zeskanuje kod, podłącza swoje konto, a grupy są z konta sklepu).
 */
@RestController
@RequestMapping("/api/stores/{storeId}/deliveries/whatsapp")
public class WhatsAppController {

    private static final String EDIT = "hasAuthority('DELIVERY_INTAKE:EDIT') "
            + "and @storeAccess.canAccess(authentication, #storeId)";

    private final WhatsAppService whatsApp;
    private final DeliveryIntakeService intake;

    public WhatsAppController(WhatsAppService whatsApp, DeliveryIntakeService intake) {
        this.whatsApp = whatsApp;
        this.intake = intake;
    }

    @GetMapping
    @PreAuthorize(EDIT)
    public WhatsAppStatusResponse status(@PathVariable UUID storeId) {
        intake.testStore(storeId);
        return whatsApp.status(storeId);
    }

    @PutMapping
    @PreAuthorize(EDIT)
    public WhatsAppStatusResponse save(@PathVariable UUID storeId, @Valid @RequestBody WhatsAppSettingsRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        return whatsApp.save(storeId, request, principal.getId());
    }

    @PostMapping("/connect")
    @PreAuthorize(EDIT)
    public WhatsAppStatusResponse connect(@PathVariable UUID storeId) {
        intake.testStore(storeId);
        return whatsApp.connect(storeId);
    }

    @PostMapping("/disconnect")
    @PreAuthorize(EDIT)
    public WhatsAppStatusResponse disconnect(@PathVariable UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        intake.testStore(storeId);
        return whatsApp.disconnect(storeId, principal.getId());
    }

    @GetMapping("/groups")
    @PreAuthorize(EDIT)
    public List<WhatsAppGroup> groups(@PathVariable UUID storeId) {
        intake.testStore(storeId);
        return whatsApp.groups(storeId);
    }

    @PostMapping("/test")
    @PreAuthorize(EDIT)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void test(@PathVariable UUID storeId) {
        intake.testStore(storeId);
        whatsApp.sendTest(storeId);
    }
}
