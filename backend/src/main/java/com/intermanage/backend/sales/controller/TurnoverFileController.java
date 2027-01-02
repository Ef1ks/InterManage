package com.intermanage.backend.sales.controller;

import java.time.YearMonth;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.sales.dto.TurnoverFileResult;
import com.intermanage.backend.sales.dto.TurnoverRuleImport;
import com.intermanage.backend.sales.dto.TurnoverRulesRequest;
import com.intermanage.backend.sales.dto.TurnoverRuleResponse;
import com.intermanage.backend.sales.service.TurnoverFileService;
import com.intermanage.backend.sales.service.TurnoverRuleService;

import jakarta.validation.Valid;

/**
 * Plik obrotów z dostawcami: szablon z portalu wraca z zakupem netto sklepu w kolumnach. Uzupełnienie niczego nie
 * zapisuje; odpowiedzi na pytania (dostawca + nomenklatura → kolumna) i odpowiedzi z poprawnego pliku z portalu zapisuje
 * {@code REPORT_SUPPLIER_TURNOVER:EDIT}, bo są wspólne dla wszystkich sklepów.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/reports/supplier-turnover")
public class TurnoverFileController {

    private final TurnoverFileService turnover;
    private final TurnoverRuleService rules;

    public TurnoverFileController(TurnoverFileService turnover, TurnoverRuleService rules) {
        this.turnover = turnover;
        this.rules = rules;
    }

    /**
     * Multipart {@code file} (CSV), opcjonalnie {@code month} ("2026-11"; bez niego miesiąc z pliku) i niezapisane
     * odpowiedzi: {@code answer=NIP|kod=idKategorii} albo {@code …=skip} (kilka).
     */
    @PostMapping(path = "/file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('REPORT_SUPPLIER_TURNOVER:VIEW') and @storeAccess.canAccess(authentication, #storeId)")
    public TurnoverFileResult fill(@PathVariable UUID storeId, @RequestParam(required = false) MultipartFile file,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @RequestParam(name = "answer", required = false) List<String> answer) {
        return turnover.fill(storeId, file, month, answers(answer));
    }

    /** Zapamiętuje odpowiedzi z okna; {@code month}: miesiąc pliku, przy którym padły. */
    @PostMapping("/rules")
    @PreAuthorize("hasAnyAuthority('REPORT_SUPPLIER_TURNOVER:EDIT', 'REPORT_LOYALTY:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public List<TurnoverRuleResponse> saveRules(@PathVariable UUID storeId,
            @Valid @RequestBody TurnoverRulesRequest request,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return rules.save(request.answers(), month, principal.getId());
    }

    /** Multipart {@code file}: plik obrotów uzupełniony w portalu; odpowiedzi wyliczone z zakupu tego sklepu. */
    @PostMapping(path = "/rules/from-file", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('REPORT_SUPPLIER_TURNOVER:EDIT') and @storeAccess.canAccess(authentication, #storeId)")
    public TurnoverRuleImport learn(@PathVariable UUID storeId, @RequestParam(required = false) MultipartFile file,
            @RequestParam(required = false) @DateTimeFormat(pattern = "yyyy-MM") YearMonth month,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return turnover.learn(storeId, file, month, principal.getId());
    }

    private static Map<String, String> answers(List<String> values) {
        Map<String, String> result = new HashMap<>();
        for (String value : values == null ? List.<String>of() : values) {
            int split = value.lastIndexOf('=');
            if (split <= 0 || split == value.length() - 1) {
                throw ApiException.badRequest("Nieprawidłowy wybór kolumny");
            }
            result.put(value.substring(0, split), value.substring(split + 1).strip());
        }
        return result;
    }
}
