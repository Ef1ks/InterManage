package com.intermanage.backend.sales.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.sales.dto.TurnoverCategoryRequest;
import com.intermanage.backend.sales.dto.TurnoverCategoryResponse;
import com.intermanage.backend.sales.service.TurnoverCategoryService;

import jakarta.validation.Valid;

/** Kategorie pliku obrotów z dostawcami: zmienia tylko właściciel (jak całe {@code /api/settings/**}). */
@RestController
@RequestMapping("/api/settings/supplier-turnover/categories")
public class TurnoverCategorySettingsController {

    private final TurnoverCategoryService categories;

    public TurnoverCategorySettingsController(TurnoverCategoryService categories) {
        this.categories = categories;
    }

    @GetMapping
    public List<TurnoverCategoryResponse> list() {
        return categories.list();
    }

    @PostMapping
    public TurnoverCategoryResponse create(@Valid @RequestBody TurnoverCategoryRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return categories.create(request, principal.getId());
    }

    /** Multipart {@code file}: szablon CSV z portalu; dopisuje brakujące kolumny jako kategorie bez nomenklatury. */
    @PostMapping(path = "/from-template", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public List<TurnoverCategoryResponse> fromTemplate(@RequestParam(required = false) MultipartFile file,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return categories.addFromTemplate(file, principal.getId());
    }

    @PutMapping("/{id}")
    public TurnoverCategoryResponse update(@PathVariable UUID id, @Valid @RequestBody TurnoverCategoryRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return categories.update(id, request, principal.getId());
    }

    /** Znacznik; „Przywróć” to {@code POST …/{id}/restore}. */
    @DeleteMapping("/{id}")
    public void delete(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        categories.delete(id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    public TurnoverCategoryResponse restore(@PathVariable UUID id) {
        return categories.restore(id);
    }
}
