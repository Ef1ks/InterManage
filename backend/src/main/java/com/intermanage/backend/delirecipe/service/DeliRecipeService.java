package com.intermanage.backend.delirecipe.service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.multipart.MultipartFile;

import com.intermanage.backend.delirecipe.component.RecipeCalculations;
import com.intermanage.backend.deliprice.entity.PriceCalculation;
import com.intermanage.backend.deliprice.dto.PriceProductResponse;
import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.common.exception.InvalidReportException;
import com.intermanage.backend.dataentry.dto.CatalogListItem;
import com.intermanage.backend.dataentry.service.DataEntryLinkService;
import com.intermanage.backend.delirecipe.component.DeliRecipeParser;
import com.intermanage.backend.delirecipe.component.RecipeAnomalies;
import com.intermanage.backend.delirecipe.dto.IngredientResponse;
import com.intermanage.backend.delirecipe.dto.RecipeArticle;
import com.intermanage.backend.delirecipe.dto.RecipeImportResponse;
import com.intermanage.backend.delirecipe.dto.RecipeItemResponse;
import com.intermanage.backend.delirecipe.dto.RecipeLinkRequest;
import com.intermanage.backend.delirecipe.dto.RecipeLinkResponse;
import com.intermanage.backend.delirecipe.dto.RecipeProduct;
import com.intermanage.backend.delirecipe.dto.RecipeRequest;
import com.intermanage.backend.delirecipe.dto.RecipeResponse;
import com.intermanage.backend.delirecipe.dto.RecipeSummary;
import com.intermanage.backend.delirecipe.entity.DeliRecipe;
import com.intermanage.backend.delirecipe.entity.DeliRecipeImport;
import com.intermanage.backend.delirecipe.entity.DeliRecipeItem;
import com.intermanage.backend.delirecipe.entity.DeliRecipeLink;
import com.intermanage.backend.delirecipe.mapper.DeliRecipeMapper;
import com.intermanage.backend.delirecipe.repository.DeliRecipeImportRepository;
import com.intermanage.backend.delirecipe.repository.DeliRecipeItemRepository;
import com.intermanage.backend.delirecipe.repository.DeliRecipeLinkRepository;
import com.intermanage.backend.delirecipe.repository.DeliRecipeRepository;
import com.intermanage.backend.deliorder.service.DeliOrderFormService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.product.repository.ProductSearch;

/**
 * Receptury garmażu: gotowe wyroby ze składem, na start z arkusza "PROPORCJE ASORTYMENT" pliku E-haccp. Wyroby
 * i składniki to nazwy; nazwa przypięta do artykułu kartoteki ({@link DeliRecipeLink}) jest przypięta w każdym
 * wyrobie, w którym występuje.
 */
@Service
public class DeliRecipeService {

    private static final Logger log = LoggerFactory.getLogger(DeliRecipeService.class);
    private static final UUID NONE = new UUID(0, 0);
    private static final int SEARCH_LIMIT = 20;

    private final DeliRecipeRepository recipes;
    private final DeliRecipeItemRepository items;
    private final DeliRecipeLinkRepository links;
    private final DeliRecipeImportRepository imports;
    private final ProductRepository products;
    private final AppUserRepository users;
    private final DeliRecipeParser parser;
    private final DataEntryLinkService linkSuggestions;
    private final DeliRecipeMapper mapper;
    private final RecipeCalculations calculations;

    public DeliRecipeService(DeliRecipeRepository recipes, DeliRecipeItemRepository items,
            DeliRecipeLinkRepository links, DeliRecipeImportRepository imports, ProductRepository products,
            AppUserRepository users, DeliRecipeParser parser, DataEntryLinkService linkSuggestions,
            DeliRecipeMapper mapper, RecipeCalculations calculations) {
        this.calculations = calculations;
        this.recipes = recipes;
        this.items = items;
        this.links = links;
        this.imports = imports;
        this.products = products;
        this.users = users;
        this.parser = parser;
        this.linkSuggestions = linkSuggestions;
        this.mapper = mapper;
    }

    @Transactional(readOnly = true)
    public List<RecipeSummary> list(UUID storeId) {
        List<DeliRecipe> all = recipes.findActive(storeId);
        Map<UUID, List<DeliRecipeItem>> byRecipe = itemsOf(all);
        Map<String, DeliRecipeLink> linked = linksOf(storeId);
        return all.stream().map(recipe -> {
            List<DeliRecipeItem> recipeItems = byRecipe.getOrDefault(recipe.getId(), List.of());
            int unlinked = (int) recipeItems.stream().filter(item -> !linked.containsKey(item.getNameKey())).count();
            int anomalies = (int) recipeItems.stream().filter(item -> anomaly(recipe, item) != null).count();
            return mapper.toSummary(recipe, linked.get(recipe.getNameKey()), recipeItems.size(), unlinked,
                    anomalies);
        }).toList();
    }

    @Transactional(readOnly = true)
    public RecipeResponse get(UUID storeId, UUID id) {
        return response(active(storeId, id), linksOf(storeId), null);
    }

    /** Składniki wszystkich wyrobów sklepu, każda nazwa raz, z liczbą wyrobów i przypiętym artykułem. */
    @Transactional(readOnly = true)
    public List<IngredientResponse> ingredients(UUID storeId) {
        List<DeliRecipe> all = recipes.findActive(storeId);
        Map<String, DeliRecipeLink> linked = linksOf(storeId);
        Map<String, Set<UUID>> recipesByKey = new LinkedHashMap<>();
        Map<String, Map<String, Integer>> namesByKey = new HashMap<>();
        for (List<DeliRecipeItem> recipeItems : itemsOf(all).values()) {
            for (DeliRecipeItem item : recipeItems) {
                recipesByKey.computeIfAbsent(item.getNameKey(), key -> new HashSet<>()).add(item.getRecipeId());
                namesByKey.computeIfAbsent(item.getNameKey(), key -> new HashMap<>())
                        .merge(item.getName(), 1, Integer::sum);
            }
        }
        return recipesByKey.entrySet().stream()
                .map(entry -> mapper.toIngredient(entry.getKey(), commonest(namesByKey.get(entry.getKey())),
                        entry.getValue().size(), linked.get(entry.getKey())))
                .sorted((a, b) -> a.name().compareToIgnoreCase(b.name()))
                .toList();
    }

    @Transactional
    public RecipeResponse create(UUID storeId, RecipeRequest request, UUID userId) {
        AppUser by = users.getReferenceById(userId);
        DeliRecipe recipe = new DeliRecipe(storeId, null, null, by);
        apply(recipe, request, NONE, by);
        recipes.save(recipe);
        saveItems(recipe.getId(), request.items(), by);
        Map<String, DeliRecipeLink> linked = linksOf(storeId);
        return response(recipe, linked, sync(recipe, linked, by));
    }

    /** Zmiana parametrów i składu; zmieniony skład zastępuje dotychczasowy (stare pozycje dostają znacznik). */
    @Transactional
    public RecipeResponse update(UUID storeId, UUID id, RecipeRequest request, UUID userId) {
        AppUser by = users.getReferenceById(userId);
        DeliRecipe recipe = active(storeId, id);
        apply(recipe, request, recipe.getId(), by);
        List<DeliRecipeItem> current = items.findActive(List.of(recipe.getId()));
        if (!sameItems(current, request.items())) {
            current.forEach(item -> item.remove(by));
            items.flush();
            saveItems(recipe.getId(), request.items(), by);
            recipe.touch(by);
        }
        Map<String, DeliRecipeLink> linked = linksOf(storeId);
        return response(recipe, linked, sync(recipe, linked, by));
    }

    @Transactional
    public void delete(UUID storeId, UUID id, UUID userId) {
        AppUser by = users.getReferenceById(userId);
        DeliRecipe recipe = active(storeId, id);
        recipe.delete(by);
        sync(recipe, Map.of(), by);
    }

    @Transactional
    public RecipeResponse restore(UUID storeId, UUID id) {
        DeliRecipe recipe = recipes.findByIdAndStoreId(id, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono wyrobu"));
        if (recipe.isDeleted()) {
            if (recipes.existsActiveName(storeId, recipe.getNameKey(), recipe.getId())) {
                throw ApiException.conflict("Jest już wyrób o nazwie „" + recipe.getName() + "”");
            }
            recipe.restore();
        }
        Map<String, DeliRecipeLink> linked = linksOf(storeId);
        return response(recipe, linked, sync(recipe, linked, null));
    }

    /**
     * Wgranie arkusza: dodaje wyroby, których nazwy jeszcze nie ma, ze składem z arkusza. Wyroby już zapisane
     * (także zmienione ręcznie) zostają bez zmian, więc plik można wgrać ponownie.
     */
    @Transactional
    public RecipeImportResponse importFile(UUID storeId, MultipartFile file, UUID userId) {
        String fileName = file.getOriginalFilename() == null ? "" : file.getOriginalFilename();
        if (file.isEmpty()) {
            throw ApiException.badRequest("Wybierz plik do wgrania");
        }
        String lowerName = fileName.toLowerCase(Locale.ROOT);
        if (!lowerName.endsWith(".xlsx") && !lowerName.endsWith(".xlsm")) {
            throw ApiException.badRequest("Obsługujemy pliki .xlsx i .xlsm (plik E-haccp).");
        }
        DeliRecipeParser.Result parsed = parse(file);
        AppUser by = users.getReferenceById(userId);
        Set<String> existing = recipes.findActive(storeId).stream().map(DeliRecipe::getNameKey)
                .collect(Collectors.toCollection(HashSet::new));
        DeliRecipeImport record = imports.save(new DeliRecipeImport(storeId,
                fileName.length() > 300 ? fileName.substring(0, 300) : fileName, by));

        List<UUID> created = new ArrayList<>();
        List<String> skipped = new ArrayList<>();
        int itemCount = 0;
        int anomalyRecipes = 0;
        for (DeliRecipeParser.Recipe row : parsed.recipes()) {
            String key = DataEntryLinkService.code(row.name());
            if (!existing.add(key)) {
                skipped.add(row.name());
                continue;
            }
            DeliRecipe recipe = new DeliRecipe(storeId, record.getId(), row.sourceNumber(), by);
            recipe.update(row.name(), key, row.batchYield(), row.chamberTemperature(), row.coreTemperature(),
                    row.mercalysFactor(), row.trialDays(), by);
            recipes.save(recipe);
            List<RecipeRequest.Item> recipeItems = row.items().stream()
                    .map(item -> new RecipeRequest.Item(item.name(), item.quantity(), item.unit())).toList();
            recipes.flush();
            saveItems(recipe.getId(), recipeItems, by);
            itemCount += recipeItems.size();
            if (row.items().stream().anyMatch(item -> RecipeAnomalies.of(DataEntryLinkService.code(item.name()),
                    item.quantity(), item.unit(), row.batchYield()) != null)) {
                anomalyRecipes++;
            }
            created.add(recipe.getId());
        }
        Map<String, DeliRecipeLink> linked = linksOf(storeId);
        recipes.findAllById(created).forEach(recipe -> sync(recipe, linked, by));
        record.finish(created.size(), skipped.size(), itemCount);
        return new RecipeImportResponse(created.size(), skipped.size(), itemCount, anomalyRecipes, skipped,
                parsed.warnings(),
                created);
    }

    /**
     * Wyroby na formularzu karty HACCP: podane stają na formularzu, pozostałe wyroby sklepu z niego schodzą (receptura
     * zostaje, np. wyrób robiony sezonowo). Zwraca listę wyrobów.
     */
    @Transactional
    public List<RecipeSummary> setOnForm(UUID storeId, List<UUID> ids) {
        Set<UUID> wanted = new HashSet<>(ids);
        for (DeliRecipe recipe : recipes.findActive(storeId)) {
            recipe.showOnForm(wanted.contains(recipe.getId()));
        }
        recipes.flush();
        return list(storeId);
    }

    /** "Cofnij" po wgraniu: wyroby dodane tym wgraniem dostają znacznik usunięcia. */
    @Transactional
    public void undoImport(UUID storeId, List<UUID> ids, UUID userId) {
        AppUser by = users.getReferenceById(userId);
        for (DeliRecipe recipe : recipes.findAllById(ids)) {
            if (recipe.getStoreId().equals(storeId) && !recipe.isDeleted()) {
                recipe.delete(by);
                sync(recipe, Map.of(), by);
            }
        }
    }

    /** Przypina nazwę do artykułu; dotychczasowe przypięcie tej nazwy dostaje znacznik. */
    @Transactional
    public RecipeLinkResponse link(UUID storeId, RecipeLinkRequest request, UUID userId) {
        String key = DataEntryLinkService.code(request.name());
        if (key.isEmpty()) {
            throw ApiException.badRequest("Podaj nazwę");
        }
        Product product = findProduct(storeId, request.itm8());
        AppUser by = users.getReferenceById(userId);
        DeliRecipeLink current = links.findActive(storeId, key).orElse(null);
        if (current != null && current.getProduct().getId().equals(product.getId())) {
            return new RecipeLinkResponse(mapper.toArticle(current), null);
        }
        if (current != null) {
            current.delete(by);
            links.flush();
        }
        DeliRecipeLink link = links.save(new DeliRecipeLink(storeId, key, product, by));
        links.flush();
        resync(storeId, key, by);
        return new RecipeLinkResponse(mapper.toArticle(link), current == null ? null : current.getId());
    }

    @Transactional
    public void unlink(UUID storeId, UUID linkId, UUID userId) {
        DeliRecipeLink link = links.findInStore(linkId, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono przypięcia"));
        if (!link.isDeleted()) {
            AppUser by = users.getReferenceById(userId);
            link.delete(by);
            links.flush();
            resync(storeId, link.getNameKey(), by);
        }
    }

    /** "Przywróć" po odpięciu albo "Cofnij" po zmianie: przypięcie wraca, a nowsze tej nazwy dostaje znacznik. */
    @Transactional
    public RecipeArticle restoreLink(UUID storeId, UUID linkId, UUID userId) {
        DeliRecipeLink link = links.findInStore(linkId, storeId)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono przypięcia"));
        if (link.isDeleted()) {
            links.findActive(storeId, link.getNameKey()).ifPresent(other -> {
                other.delete(users.getReferenceById(userId));
                links.flush();
            });
            link.restore();
            links.flush();
            resync(storeId, link.getNameKey(), users.getReferenceById(userId));
        }
        return mapper.toArticle(link);
    }

    /** Propozycje artykułów o podobnej nazwie, jak przy przypinaniu kodów we wprowadzaniu danych. */
    public List<CatalogListItem> suggestions(UUID storeId, String text) {
        return linkSuggestions.suggestions(storeId, text, null);
    }

    @Transactional(readOnly = true)
    public List<RecipeProduct> searchProducts(UUID storeId, String query) {
        List<String> words = ProductSearch.words(query);
        if (String.join("", words).length() < DeliOrderFormService.MIN_SEARCH_LENGTH) {
            throw ApiException.badRequest("Wpisz co najmniej " + DeliOrderFormService.MIN_SEARCH_LENGTH + " znaki");
        }
        return mapper.toProducts(products.findBy(ProductSearch.inStoreMatching(storeId, words),
                q -> q.sortBy(ProductSearch.ORDER).limit(SEARCH_LIMIT).all()));
    }

    private void apply(DeliRecipe recipe, RecipeRequest request, UUID exceptId, AppUser by) {
        String name = request.name().replaceAll("\\s+", " ").strip();
        String key = DataEntryLinkService.code(name);
        if (recipes.existsActiveName(recipe.getStoreId(), key, exceptId)) {
            throw ApiException.conflict("Jest już wyrób o nazwie „" + name + "”");
        }
        recipe.update(name, key, request.batchYield(), request.chamberTemperature(), request.coreTemperature(),
                request.mercalysFactor(), request.trialDays(), by);
        if (request.onForm() != null) {
            recipe.showOnForm(request.onForm());
        }
        short vatRate = request.vatRate() != null ? request.vatRate() : recipe.getVatRate();
        if (vatRate != 0 && vatRate != 5 && vatRate != 8 && vatRate != 23) {
            throw ApiException.badRequest("Stawka VAT to 0, 5, 8 albo 23%");
        }
        if (!PriceCalculation.markupReachable(request.targetMarkup(), vatRate)) {
            String message = PriceCalculation.unreachableMarkupMessage(vatRate);
            throw ApiException.badRequest(message).withProperty("errors", Map.of("targetMarkup", message));
        }
        recipe.price(vatRate, request.targetMarkup(), request.manualPrice(), request.laborMinutes(),
                request.laborRate());
    }

    /** Kalkulacja receptury w Kalkulatorze cen po zmianie receptury; zwraca uwagę dla edytora. */
    private String sync(DeliRecipe recipe, Map<String, DeliRecipeLink> linked, AppUser by) {
        items.flush();
        List<DeliRecipeItem> recipeItems = recipe.getId() == null ? List.of()
                : items.findActive(List.of(recipe.getId()));
        return calculations.sync(recipe, recipeItems, linked, by);
    }

    /** Przypięcie nazwy zmienia kalkulacje wszystkich receptur z tą nazwą (wyrób albo składnik). */
    private void resync(UUID storeId, String nameKey, AppUser by) {
        List<DeliRecipe> all = recipes.findActive(storeId);
        Map<UUID, List<DeliRecipeItem>> byRecipe = itemsOf(all);
        Map<String, DeliRecipeLink> linked = linksOf(storeId);
        for (DeliRecipe recipe : all) {
            List<DeliRecipeItem> recipeItems = byRecipe.getOrDefault(recipe.getId(), List.of());
            if (recipe.getNameKey().equals(nameKey)
                    || recipeItems.stream().anyMatch(item -> item.getNameKey().equals(nameKey))) {
                calculations.sync(recipe, recipeItems, linked, by);
            }
        }
    }

    private void saveItems(UUID recipeId, List<RecipeRequest.Item> request, AppUser by) {
        List<DeliRecipeItem> saved = new ArrayList<>();
        for (int i = 0; i < request.size(); i++) {
            RecipeRequest.Item item = request.get(i);
            String name = item.name().replaceAll("\\s+", " ").strip();
            saved.add(new DeliRecipeItem(recipeId, i, name, DataEntryLinkService.code(name),
                    item.quantity().setScale(3, java.math.RoundingMode.HALF_UP), item.unit(), by));
        }
        items.saveAll(saved);
    }

    private static boolean sameItems(List<DeliRecipeItem> current, List<RecipeRequest.Item> request) {
        if (current.size() != request.size()) {
            return false;
        }
        for (int i = 0; i < current.size(); i++) {
            DeliRecipeItem item = current.get(i);
            RecipeRequest.Item wanted = request.get(i);
            if (!item.getName().equals(wanted.name().replaceAll("\\s+", " ").strip())
                    || item.getQuantity().compareTo(wanted.quantity()) != 0
                    || !Objects.equals(item.getUnit(), wanted.unit())) {
                return false;
            }
        }
        return true;
    }

    private RecipeResponse response(DeliRecipe recipe, Map<String, DeliRecipeLink> linked, String note) {
        List<DeliRecipeItem> current = recipe.getId() == null ? List.of() : items.findActive(List.of(recipe.getId()));
        PriceCalculation calculation = calculations.current(recipe);
        List<Product> articles = current.stream().map(item -> linked.get(item.getNameKey())).filter(Objects::nonNull)
                .map(DeliRecipeLink::getProduct).toList();
        Map<UUID, PriceProductResponse> prices = calculations.prices(recipe.getStoreId(), calculation, articles);
        List<RecipeItemResponse> recipeItems = current.stream()
                .map(item -> {
                    DeliRecipeLink link = linked.get(item.getNameKey());
                    return mapper.toItem(item, link, anomaly(recipe, item),
                            link == null ? null : prices.get(link.getProduct().getId()));
                })
                .toList();
        return mapper.toResponse(recipe, linked.get(recipe.getNameKey()), recipeItems,
                calculations.summary(calculation), note);
    }

    private static String anomaly(DeliRecipe recipe, DeliRecipeItem item) {
        return RecipeAnomalies.of(item.getNameKey(), item.getQuantity(), item.getUnit(), recipe.getBatchYield());
    }

    private DeliRecipe active(UUID storeId, UUID id) {
        return recipes.findByIdAndStoreId(id, storeId).filter(recipe -> !recipe.isDeleted())
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono wyrobu"));
    }

    private Map<UUID, List<DeliRecipeItem>> itemsOf(List<DeliRecipe> all) {
        if (all.isEmpty()) {
            return Map.of();
        }
        return items.findActive(all.stream().map(DeliRecipe::getId).toList()).stream()
                .collect(Collectors.groupingBy(DeliRecipeItem::getRecipeId));
    }

    private Map<String, DeliRecipeLink> linksOf(UUID storeId) {
        return links.findActive(storeId).stream()
                .collect(Collectors.toMap(DeliRecipeLink::getNameKey, Function.identity(), (first, second) -> first));
    }

    private Product findProduct(UUID storeId, String raw) {
        String itm8 = raw.strip();
        if (itm8.matches("\\d{1,12}")) {
            itm8 = "0".repeat(13 - itm8.length()) + itm8;
        }
        return products.findByStoreIdAndItm8(storeId, itm8)
                .orElseThrow(() -> ApiException.notFound("Nie znaleziono artykułu w kartotece"));
    }

    private static String commonest(Map<String, Integer> names) {
        return names.entrySet().stream()
                .max(Map.Entry.<String, Integer>comparingByValue()
                        .thenComparing(Map.Entry.comparingByKey(Comparator.reverseOrder())))
                .map(Map.Entry::getKey).orElse("");
    }

    private DeliRecipeParser.Result parse(MultipartFile file) {
        Path temp = null;
        try {
            temp = Files.createTempFile("deli-recipes-", ".xlsx");
            file.transferTo(temp);
            return parser.parse(temp);
        } catch (InvalidReportException e) {
            throw ApiException.badRequest(e.getMessage())
                    .withProperty("rowErrors", e.errors())
                    .withProperty("rowErrorCount", e.errorCount());
        } catch (IOException e) {
            log.warn("Nie udało się odczytać arkusza receptur", e);
            throw ApiException.badRequest("Nie udało się odczytać pliku. Sprawdź, czy nie jest uszkodzony.");
        } finally {
            if (temp != null) {
                try {
                    Files.deleteIfExists(temp);
                } catch (IOException e) {
                    log.warn("Nie udało się usunąć pliku tymczasowego {}", temp, e);
                }
            }
        }
    }
}
