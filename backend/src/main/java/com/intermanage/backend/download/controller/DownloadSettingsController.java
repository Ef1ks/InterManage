package com.intermanage.backend.download.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.download.dto.DownloadChangesRequest;
import com.intermanage.backend.download.dto.DownloadRequest;
import com.intermanage.backend.download.dto.DownloadResponse;
import com.intermanage.backend.download.service.DownloadService;

import jakarta.validation.Valid;

/** Zarządzanie stroną „Do pobrania” (tylko właściciel, jak całe {@code /api/settings/**}). Każda zmiana zwraca listę. */
@RestController
@RequestMapping("/api/settings/downloads")
public class DownloadSettingsController {

    private final DownloadService downloads;

    public DownloadSettingsController(DownloadService downloads) {
        this.downloads = downloads;
    }

    /**
     * Nowa pozycja: multipart {@code title}, {@code description}, opcjonalnie {@code file} z {@code version}, listą
     * zmian ({@code added}, {@code changed}, {@code fixed}: wpis w linii) i {@code announce} (baner u pracowników).
     * {@code agentPackage}: paczka agenta sklepu (ZIP z folderem agenta i wersją), z której agenty same się aktualizują.
     * {@code icon}: ikona pozycji (PNG, JPEG, WebP albo ICO, do 1 MB).
     */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public List<DownloadResponse> create(@RequestParam String title,
            @RequestParam(required = false) String description,
            @RequestParam(required = false) MultipartFile file, @RequestParam(required = false) String version,
            @RequestParam(required = false) String added, @RequestParam(required = false) String changed,
            @RequestParam(required = false) String fixed, @RequestParam(defaultValue = "true") boolean announce,
            @RequestParam(defaultValue = "false") boolean agentPackage,
            @RequestParam(required = false) MultipartFile icon,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        downloads.create(valid(title, description, agentPackage), file, version, new DownloadChangesRequest(added, changed, fixed),
                announce, icon, principal.getId());
        return downloads.list(true, principal.getId());
    }

    @PutMapping("/{id}")
    public List<DownloadResponse> update(@PathVariable UUID id, @Valid @RequestBody DownloadRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        downloads.update(id, request);
        return downloads.list(true, principal.getId());
    }

    /**
     * Nowa wersja pliku (multipart {@code file}, opcjonalnie wersja, lista zmian i {@code announce}). {@code agentPackage}
     * zmienia oznaczenie paczki agenta razem z plikiem, więc sprawdzany jest nowy plik, nie dotychczasowy.
     */
    @PutMapping(path = "/{id}/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public List<DownloadResponse> replaceFile(@PathVariable UUID id, @RequestParam("file") MultipartFile file,
            @RequestParam(required = false) String version, @RequestParam(required = false) String added,
            @RequestParam(required = false) String changed, @RequestParam(required = false) String fixed,
            @RequestParam(defaultValue = "true") boolean announce,
            @RequestParam(required = false) Boolean agentPackage,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        downloads.replaceFile(id, file, version, new DownloadChangesRequest(added, changed, fixed), announce,
                agentPackage, principal.getId());
        return downloads.list(true, principal.getId());
    }

    /** Poprawka listy zmian obowiązującej wersji (bez nowego pliku i bez ponownego banera). */
    @PutMapping("/{id}/changes")
    public List<DownloadResponse> updateChanges(@PathVariable UUID id, @RequestBody DownloadChangesRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        downloads.updateChanges(id, request, principal.getId());
        return downloads.list(true, principal.getId());
    }

    /** Ikona pozycji (multipart {@code icon}: PNG, JPEG, WebP albo ICO, do 1 MB); poprzednia zostaje w bazie. */
    @PutMapping(path = "/{id}/icon", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public List<DownloadResponse> setIcon(@PathVariable UUID id, @RequestParam("icon") MultipartFile icon,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        downloads.setIcon(id, icon, principal.getId());
        return downloads.list(true, principal.getId());
    }

    /** Usuwa ikonę (znacznik); „Przywróć” to {@code POST …/{id}/icon/restore}. */
    @DeleteMapping("/{id}/icon")
    public List<DownloadResponse> removeIcon(@PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        downloads.removeIcon(id, principal.getId());
        return downloads.list(true, principal.getId());
    }

    @PostMapping("/{id}/icon/restore")
    public List<DownloadResponse> restoreIcon(@PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        downloads.restoreIcon(id);
        return downloads.list(true, principal.getId());
    }

    /** Usuwa pozycję (znacznik); „Przywróć” to {@code POST …/{id}/restore}. */
    @DeleteMapping("/{id}")
    public List<DownloadResponse> remove(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        downloads.remove(id, principal.getId());
        return downloads.list(true, principal.getId());
    }

    @PostMapping("/{id}/restore")
    public List<DownloadResponse> restore(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        downloads.restore(id);
        return downloads.list(true, principal.getId());
    }

    private static DownloadRequest valid(String title, String description, boolean agentPackage) {
        if (title == null || title.isBlank()) {
            throw ApiException.badRequest("Podaj nazwę");
        }
        if (title.strip().length() > 120) {
            throw ApiException
                    .badRequest("Nazwa może mieć najwyżej 120 znaków");
        }
        if (description != null && description.length() > 2000) {
            throw ApiException
                    .badRequest("Opis może mieć najwyżej 2000 znaków");
        }
        return new DownloadRequest(title, description, agentPackage);
    }
}
