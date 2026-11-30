package com.intermanage.backend.delirecipe.controller;

import java.util.List;
import java.util.UUID;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.auth.security.AppUserPrincipal;
import com.intermanage.backend.dataentry.dto.CatalogListItem;
import com.intermanage.backend.delirecipe.dto.IngredientResponse;
import com.intermanage.backend.delirecipe.dto.RecipeArticle;
import com.intermanage.backend.delirecipe.dto.RecipeFormRequest;
import com.intermanage.backend.delirecipe.dto.RecipeIdsRequest;
import com.intermanage.backend.delirecipe.dto.RecipeImportResponse;
import com.intermanage.backend.delirecipe.dto.RecipeLinkRequest;
import com.intermanage.backend.delirecipe.dto.RecipeLinkResponse;
import com.intermanage.backend.delirecipe.dto.RecipeProduct;
import com.intermanage.backend.delirecipe.dto.RecipeRequest;
import com.intermanage.backend.delirecipe.dto.RecipeResponse;
import com.intermanage.backend.delirecipe.dto.RecipeSummary;
import com.intermanage.backend.delirecipe.service.DeliRecipeService;

import jakarta.validation.Valid;

/**
 * Receptury wędlin rzeźni (uprawnienie rzeźni): gotowe wyroby ze składem, wgranie z pliku E-haccp i przypinanie
 * nazw wyrobów i składników do artykułów kartoteki.
 */
@RestController
@RequestMapping("/api/stores/{storeId}/deli-recipes")
public class DeliRecipeController {

    private static final String STORE = " and @storeAccess.canAccess(authentication, #storeId)";
    private static final String VIEW = "hasAuthority('BUTCHER_PRODUCTION:VIEW')" + STORE;
    private static final String EDIT = "hasAuthority('BUTCHER_PRODUCTION:EDIT')" + STORE;

    private final DeliRecipeService service;

    public DeliRecipeController(DeliRecipeService service) {
        this.service = service;
    }

    @GetMapping
    @PreAuthorize(VIEW)
    public List<RecipeSummary> list(@PathVariable UUID storeId) {
        return service.list(storeId);
    }

    @GetMapping("/ingredients")
    @PreAuthorize(VIEW)
    public List<IngredientResponse> ingredients(@PathVariable UUID storeId) {
        return service.ingredients(storeId);
    }

    @GetMapping("/products")
    @PreAuthorize(VIEW)
    public List<RecipeProduct> products(@PathVariable UUID storeId, @RequestParam String query) {
        return service.searchProducts(storeId, query);
    }

    @GetMapping("/link-suggestions")
    @PreAuthorize(VIEW)
    public List<CatalogListItem> suggestions(@PathVariable UUID storeId, @RequestParam String text) {
        return service.suggestions(storeId, text);
    }

    @GetMapping("/{id}")
    @PreAuthorize(VIEW)
    public RecipeResponse get(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.get(storeId, id);
    }

    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    @PreAuthorize(EDIT)
    public RecipeResponse create(@PathVariable UUID storeId, @Valid @RequestBody RecipeRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.create(storeId, request, principal.getId());
    }

    @PutMapping("/{id}")
    @PreAuthorize(EDIT)
    public RecipeResponse update(@PathVariable UUID storeId, @PathVariable UUID id,
            @Valid @RequestBody RecipeRequest request, @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.update(storeId, id, request, principal.getId());
    }

    /** Usunięcie (znacznik); "Przywróć" to {@code POST …/{id}/restore}. */
    @DeleteMapping("/{id}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(EDIT)
    public void delete(@PathVariable UUID storeId, @PathVariable UUID id,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.delete(storeId, id, principal.getId());
    }

    @PostMapping("/{id}/restore")
    @PreAuthorize(EDIT)
    public RecipeResponse restore(@PathVariable UUID storeId, @PathVariable UUID id) {
        return service.restore(storeId, id);
    }

    /** Arkusz "PROPORCJE ASORTYMENT" pliku E-haccp; wyroby, które już są, zostają bez zmian. */
    @PostMapping("/import")
    @PreAuthorize(EDIT)
    public RecipeImportResponse importFile(@PathVariable UUID storeId, @RequestParam("file") MultipartFile file,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.importFile(storeId, file, principal.getId());
    }

    /** Wyroby na formularzu karty HACCP: cała lista, pozostałe schodzą z formularza. */
    @PutMapping("/form")
    @PreAuthorize(EDIT)
    public List<RecipeSummary> setOnForm(@PathVariable UUID storeId, @Valid @RequestBody RecipeFormRequest request) {
        return service.setOnForm(storeId, request.ids());
    }

    @PostMapping("/import/undo")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(EDIT)
    public void undoImport(@PathVariable UUID storeId, @Valid @RequestBody RecipeIdsRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.undoImport(storeId, request.ids(), principal.getId());
    }

    /** Przypięcie nazwy wyrobu albo składnika do artykułu: działa w każdym wyrobie z tą nazwą. */
    @PutMapping("/links")
    @PreAuthorize(EDIT)
    public RecipeLinkResponse link(@PathVariable UUID storeId, @Valid @RequestBody RecipeLinkRequest request,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.link(storeId, request, principal.getId());
    }

    @DeleteMapping("/links/{linkId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    @PreAuthorize(EDIT)
    public void unlink(@PathVariable UUID storeId, @PathVariable UUID linkId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        service.unlink(storeId, linkId, principal.getId());
    }

    @PostMapping("/links/{linkId}/restore")
    @PreAuthorize(EDIT)
    public RecipeArticle restoreLink(@PathVariable UUID storeId, @PathVariable UUID linkId,
            @AuthenticationPrincipal AppUserPrincipal principal) {
        return service.restoreLink(storeId, linkId, principal.getId());
    }
}
