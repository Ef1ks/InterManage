package com.intermanage.backend.product.controller;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import com.intermanage.backend.agent.dto.AgentMacroApi;
import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.dataentry.component.LabelFile;
import com.intermanage.backend.dataentry.service.DataEntryProtocolService.ProtocolFile;
import com.intermanage.backend.product.dto.PriceLabelsFileRequest;
import com.intermanage.backend.product.dto.PriceMarkdownBatchRequest;
import com.intermanage.backend.product.dto.PriceMarkdownIdsRequest;
import com.intermanage.backend.product.dto.PriceMarkdownItem;
import com.intermanage.backend.product.dto.PriceMarkdownMacroRequest;
import com.intermanage.backend.product.dto.PriceMarkdownRequest;
import com.intermanage.backend.product.service.PriceMarkdownMacroService;
import com.intermanage.backend.product.service.PriceMarkdownService;
import com.intermanage.backend.promotion.service.PromotionSetupService;
import com.intermanage.backend.promotion.service.PromotionSetupService.MarkdownPrices;

import jakarta.validation.Valid;

/** Przeceny z karty artykułu i lista cenówek; każda zmiana zwraca listę. */
@RestController
@RequestMapping("/api/stores/{storeId}/price-markdowns")
public class PriceMarkdownController {

    private static final String VIEW =
            "hasAuthority('INVENTORY:VIEW') and @storeAccess.canAccess(authentication, #storeId)";
    private static final String EDIT =
            "hasAuthority('INVENTORY:EDIT') and @storeAccess.canAccess(authentication, #storeId)";
    /**
     * Lista cenówek i jej plik: też ustawianie promocji ({@code DATA_ENTRY:VIEW}), bo każdy artykuł z jego makra trafia
     * na listę, a cenówki drukuje osoba, która ustawiła promocje.
     */
    private static final String LABELS =
            "(hasAuthority('INVENTORY:EDIT') or hasAuthority('DATA_ENTRY:VIEW')) and @storeAccess.canAccess(authentication, #storeId)";
    private static final String LIST =
            "(hasAuthority('INVENTORY:VIEW') or hasAuthority('DATA_ENTRY:VIEW')) and @storeAccess.canAccess(authentication, #storeId)";

    private final PriceMarkdownService markdowns;

    private final PromotionSetupService promotionSetup;

    private final PriceMarkdownMacroService remote;

    public PriceMarkdownController(PriceMarkdownService markdowns, PromotionSetupService promotionSetup,
            PriceMarkdownMacroService remote) {
        this.markdowns = markdowns;
        this.promotionSetup = promotionSetup;
        this.remote = remote;
    }

    @GetMapping
    @PreAuthorize(LIST)
    public List<PriceMarkdownItem> list(@PathVariable UUID storeId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return markdowns.list(storeId, principal.getId());
    }

    /** Cena bez promocji i ostatnia dostawa artykułu do okna przeceny (jak w ustawianiu promocji); 404 spoza kartoteki. */
    @GetMapping("/prices")
    @PreAuthorize(VIEW)
    public ResponseEntity<MarkdownPrices> prices(@PathVariable UUID storeId, @RequestParam String itm8) {
        MarkdownPrices prices = promotionSetup.markdownPrices(storeId, itm8);
        return prices == null ? ResponseEntity.notFound().build() : ResponseEntity.ok(prices);
    }

    @PostMapping
    @PreAuthorize(EDIT)
    public List<PriceMarkdownItem> create(@PathVariable UUID storeId, @Valid @RequestBody PriceMarkdownRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return markdowns.create(storeId, request, principal.getId());
    }

    /**
     * Przecena zlecona na komputer sklepu: artykuł na liście cenówek i makro, które wpisze taryfę i wyśle ceny na kasy.
     * Postęp zlecenia daje {@code GET /api/stores/{storeId}/agent-macros/{id}}.
     */
    @PostMapping("/macro")
    @PreAuthorize(EDIT)
    public AgentMacroApi.Job macro(@PathVariable UUID storeId, @Valid @RequestBody PriceMarkdownMacroRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return remote.run(storeId, request, principal.getId());
    }

    /** Artykuły z makra ustawiania promocji; wszystkie albo żaden. */
    @PostMapping("/batch")
    @PreAuthorize(LABELS)
    public List<PriceMarkdownItem> createAll(@PathVariable UUID storeId,
            @Valid @RequestBody PriceMarkdownBatchRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return markdowns.createAll(storeId, request.items(), principal.getId());
    }

    /** Plik ETIQUETTE; zapisuje go przeglądarka w folderze plików PROTO i dopiero wtedy woła {@code labels-generated}. */
    @PostMapping("/labels-file")
    @PreAuthorize(LABELS)
    public ResponseEntity<byte[]> labelsFile(@PathVariable UUID storeId,
            @Valid @RequestBody PriceLabelsFileRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        Map<UUID, Integer> counts = new LinkedHashMap<>();
        request.chosen().forEach(item -> counts.merge(item.id(), item.count(), Math::max));
        if (counts.isEmpty()) {
            throw ApiException.badRequest("Wybierz cenówki do pliku");
        }
        ProtocolFile file = markdowns.labels(storeId, counts, request.name(), principal.getId(),
                principal.getUsername());
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION,
                        ContentDisposition.attachment().filename(file.fileName(), StandardCharsets.UTF_8).build().toString())
                .contentType(MediaType.parseMediaType(LabelFile.CONTENT_TYPE))
                .body(file.content());
    }

    @PostMapping("/labels-generated")
    @PreAuthorize(LABELS)
    public List<PriceMarkdownItem> labelsGenerated(@PathVariable UUID storeId,
            @Valid @RequestBody PriceMarkdownIdsRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return markdowns.markLabelsGenerated(storeId, request.ids(), principal.getId());
    }

    @PostMapping("/delete")
    @PreAuthorize(LABELS)
    public List<PriceMarkdownItem> delete(@PathVariable UUID storeId,
            @Valid @RequestBody PriceMarkdownIdsRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return markdowns.delete(storeId, request.ids(), principal.getId());
    }

    @PostMapping("/restore")
    @PreAuthorize(LABELS)
    public List<PriceMarkdownItem> restore(@PathVariable UUID storeId,
            @Valid @RequestBody PriceMarkdownIdsRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return markdowns.restore(storeId, request.ids(), principal.getId());
    }
}
