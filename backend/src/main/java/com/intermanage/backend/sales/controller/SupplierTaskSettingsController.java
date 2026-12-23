package com.intermanage.backend.sales.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.sales.dto.SupplierTaskAnswerResponse;
import com.intermanage.backend.sales.dto.SupplierTaskListResponse;
import com.intermanage.backend.sales.service.SupplierTaskService;

/** Lista zadań dostawców i zapamiętane odpowiedzi: tylko właściciel (jak całe {@code /api/settings/**}). */
@RestController
@RequestMapping("/api/settings/supplier-tasks")
public class SupplierTaskSettingsController {

    private final SupplierTaskService tasks;

    public SupplierTaskSettingsController(SupplierTaskService tasks) {
        this.tasks = tasks;
    }

    /** Obowiązująca lista; 204, gdy żadnej nie wgrano. */
    @GetMapping
    public ResponseEntity<SupplierTaskListResponse> current() {
        SupplierTaskListResponse current = tasks.current();
        return current == null ? ResponseEntity.noContent().build() : ResponseEntity.ok(current);
    }

    /** Multipart {@code file} (.xlsx): nowa lista zastępuje poprzednią we wszystkich sklepach. */
    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public SupplierTaskListResponse upload(@RequestParam(required = false) MultipartFile file,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return tasks.upload(file, principal.getId());
    }

    /** Znacznik; wraca poprzednia lista. */
    @DeleteMapping("/{id}")
    public void delete(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        tasks.delete(id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    public void restore(@PathVariable UUID id) {
        tasks.restore(id);
    }

    @GetMapping("/answers")
    public List<SupplierTaskAnswerResponse> answers() {
        return tasks.answers();
    }

    @DeleteMapping("/answers/{id}")
    public void deleteAnswer(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        tasks.deleteAnswer(id, principal.getId());
    }

    @PostMapping("/answers/{id}/restore")
    public void restoreAnswer(@PathVariable UUID id) {
        tasks.restoreAnswer(id);
    }
}
