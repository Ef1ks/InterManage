package com.intermanage.backend.sales.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.sales.dto.TurnoverRuleResponse;
import com.intermanage.backend.sales.service.TurnoverRuleService;

/** Zapamiętane odpowiedzi pliku obrotów w Ustawieniach: przegląd i usuwanie tylko dla właściciela. */
@RestController
@RequestMapping("/api/settings/supplier-turnover/rules")
public class TurnoverRuleSettingsController {

    private final TurnoverRuleService rules;

    public TurnoverRuleSettingsController(TurnoverRuleService rules) {
        this.rules = rules;
    }

    @GetMapping
    public List<TurnoverRuleResponse> list() {
        return rules.list();
    }

    /** Znacznik; „Przywróć” to {@code POST …/{id}/restore}. Bez odpowiedzi plik zapyta o tę nomenklaturę ponownie. */
    @DeleteMapping("/{id}")
    public void delete(@PathVariable UUID id, @AuthenticationPrincipal AppUserPrincipal principal) {
        rules.delete(id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    public TurnoverRuleResponse restore(@PathVariable UUID id) {
        return rules.restore(id);
    }
}
