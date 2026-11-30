package com.intermanage.backend.butcher.service;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.auth.repository.AppUserRepository;
import com.intermanage.backend.butcher.component.ButcherPdf;
import com.intermanage.backend.butcher.dto.ButcherCardRequest;
import com.intermanage.backend.butcher.dto.ButcherCardResponse;
import com.intermanage.backend.butcher.dto.ButcherCardSummary;
import com.intermanage.backend.butcher.dto.RawBatchResponse;
import com.intermanage.backend.butcher.entity.ButcherCard;
import com.intermanage.backend.butcher.entity.ButcherCardItem;
import com.intermanage.backend.butcher.entity.ButcherCardLine;
import com.intermanage.backend.butcher.mapper.ButcherMapper;
import com.intermanage.backend.butcher.repository.ButcherCardRepository;
import com.intermanage.backend.butcher.repository.RawBatchRepository;
import com.intermanage.backend.common.component.StoreTime;
import com.intermanage.backend.common.exception.ApiException;
import com.intermanage.backend.delirecipe.component.RecipeAnomalies;
import com.intermanage.backend.delirecipe.dto.IngredientResponse;
import com.intermanage.backend.delirecipe.entity.DeliRecipe;
import com.intermanage.backend.delirecipe.entity.DeliRecipeItem;
import com.intermanage.backend.delirecipe.entity.DeliRecipeLink;
import com.intermanage.backend.delirecipe.repository.DeliRecipeItemRepository;
import com.intermanage.backend.delirecipe.repository.DeliRecipeLinkRepository;
import com.intermanage.backend.delirecipe.repository.DeliRecipeRepository;
import com.intermanage.backend.delirecipe.service.DeliRecipeService;
import com.intermanage.backend.document.service.DocumentService;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.store.entity.Store;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Karty HACCP rzeźni: pracownik wpisuje na formularzu ilość gotowego wyrobu, a karta liczy z receptury, ile mięsa
 * i przypraw zeszło (ilość z receptury × wyprodukowane ÷ ilość gotowego z partii) i bierze numery partii surowca
 * z najnowszych przyjęć do dnia produkcji. Partia wyrobu to data/numer wyrobu, termin = data + dni z próby.
 */
@Service
public class ButcherCardService {

    private static final DateTimeFormatter BATCH_DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    private static final int LIST_DAYS = 366;

    private final ButcherCardRepository cards;
    private final RawBatchRepository batches;
    private final DeliRecipeRepository recipes;
    private final DeliRecipeItemRepository recipeItems;
    private final DeliRecipeLinkRepository links;
    private final DeliRecipeService recipeService;
    private final StoreRepository stores;
    private final AppUserRepository users;
    private final ButcherMapper mapper;
    private final ButcherPdf pdf;

    public ButcherCardService(ButcherCardRepository cards, RawBatchRepository batches, DeliRecipeRepository recipes,
            DeliRecipeItemRepository recipeItems, DeliRecipeLinkRepository links, DeliRecipeService recipeService,
            StoreRepository stores, AppUserRepository users, ButcherMapper mapper, ButcherPdf pdf) {
        this.cards = cards;
        this.batches = batches;
        this.recipes = recipes;
        this.recipeItems = recipeItems;
        this.links = links;
        this.recipeService = recipeService;
        this.stores = stores;
        this.users = users;
        this.mapper = mapper;
        this.pdf = pdf;
    }

    @Transactional(readOnly = true)
    public List<ButcherCardSummary> list(UUID storeId, LocalDate from, LocalDate to) {
        if (from.isAfter(to) || from.plusDays(LIST_DAYS).isBefore(to)) {
            throw ApiException.badRequest("Wybierz okres do roku");
        }
        return mapper.toSummaries(cards.findInPeriod(storeId, from, to));
    }

    @Transactional(readOnly = true)
    public ButcherCardResponse get(UUID storeId, UUID id) {
        return mapper.toResponse(find(storeId, id));
    }

    @Transactional
    public ButcherCardResponse create(UUID storeId, ButcherCardRequest request, UUID userId) {
        AppUser by = users.getReferenceById(userId);
        ButcherCard card = new ButcherCard(storeId, by);
        card.update(request.productionDate(), lines(storeId, request), by);
        return mapper.toResponse(cards.save(card));
    }

    /** Zmiana daty albo ilości liczy rozchód i partie surowca od nowa. */
    @Transactional
    public ButcherCardResponse update(UUID storeId, UUID id, ButcherCardRequest request, UUID userId) {
        ButcherCard card = find(storeId, id);
        if (card.isDeleted()) {
            throw ApiException.conflict("Karta jest usunięta. Przywróć ją, żeby ją zmienić.");
        }
        card.update(request.productionDate(), lines(storeId, request), users.getReferenceById(userId));
        return mapper.toResponse(cards.saveAndFlush(card));
    }

    @Transactional
    public void delete(UUID storeId, UUID id, UUID userId) {
        ButcherCard card = find(storeId, id);
        if (!card.isDeleted()) {
            card.delete(users.getReferenceById(userId));
        }
    }

    @Transactional
    public ButcherCardResponse restore(UUID storeId, UUID id) {
        ButcherCard card = find(storeId, id);
        card.restore();
        return mapper.toResponse(card);
    }

    /** Rejestr produkcji wędlin oraz rozchodu przypraw i dodatków (arkusz PRODUKCJA). */
    @Transactional(readOnly = true)
    public DocumentService.ExportFile registerPdf(UUID storeId, UUID id) {
        ButcherCard card = find(storeId, id);
        return new DocumentService.ExportFile("rejestr-produkcji-" + card.getProductionDate() + ".pdf",
                "application/pdf", pdf.register(register(storeId, card)));
    }

    /** Protokoły przekazania wewnętrznego do działu wędliny, po jednym na wyrób. */
    @Transactional(readOnly = true)
    public DocumentService.ExportFile transfersPdf(UUID storeId, UUID id) {
        ButcherCard card = find(storeId, id);
        return new DocumentService.ExportFile("przekazanie-" + card.getProductionDate() + ".pdf", "application/pdf",
                pdf.transfers(register(storeId, card)));
    }

    /** Formularz do wydruku: wyroby z formularza alfabetycznie z kodem do zeskanowania. */
    @Transactional(readOnly = true)
    public byte[] formPdf(UUID storeId) {
        List<ButcherPdf.FormLine> lines = recipes.findActive(storeId).stream().filter(DeliRecipe::isOnForm)
                .sorted(Comparator.comparing(DeliRecipe::getName, String.CASE_INSENSITIVE_ORDER))
                .map(recipe -> new ButcherPdf.FormLine(recipe.getName(), code(recipe))).toList();
        if (lines.isEmpty()) {
            throw ApiException.conflict("Żaden wyrób nie jest na formularzu. Dodaj wyroby w Recepturach.");
        }
        return pdf.form(new ButcherPdf.Form(storeLabel(storeId), lines));
    }

    /**
     * Składniki receptur z bieżącą partią (najnowsze przyjęcie do dziś): z tych partii będą dzisiejsze karty.
     * Najpierw składniki bez partii.
     */
    @Transactional(readOnly = true)
    public List<RawBatchResponse> rawBatches(UUID storeId) {
        List<IngredientResponse> ingredients = recipeService.ingredients(storeId);
        Set<UUID> productIds = ingredients.stream().filter(ingredient -> ingredient.article() != null)
                .map(ingredient -> ingredient.article().productId()).collect(Collectors.toSet());
        Map<UUID, RawBatchRepository.CurrentBatch> current = current(storeId, productIds,
                LocalDate.now(StoreTime.ZONE));
        return ingredients.stream().map(ingredient -> {
            RawBatchRepository.CurrentBatch batch = ingredient.article() == null ? null
                    : current.get(ingredient.article().productId());
            return new RawBatchResponse(ingredient.nameKey(), ingredient.name(), ingredient.recipeCount(),
                    RecipeAnomalies.isRawMeat(ingredient.nameKey()),
                    ingredient.article() == null ? null : ingredient.article().itm8(),
                    ingredient.article() == null ? null : ingredient.article().name(),
                    batch == null ? null : batch.getBatchNumber(), batch == null ? null : batch.getDeliveryDate(),
                    batch == null ? null : batch.getDeliveryId(), batch == null ? null : batch.getDocumentNumber(),
                    batch == null ? null : batch.getSupplierName());
        }).sorted(Comparator.comparing((RawBatchResponse batch) -> batch.batchNumber() != null)
                .thenComparing(batch -> !batch.meat())
                .thenComparing(RawBatchResponse::name, String.CASE_INSENSITIVE_ORDER))
                .toList();
    }

    /** Kod wyrobu na formularzu: W i stały numer, np. W0012. */
    public static String code(DeliRecipe recipe) {
        return "W" + String.format("%04d", recipe.getCardCode());
    }

    private List<ButcherCardLine> lines(UUID storeId, ButcherCardRequest request) {
        List<UUID> recipeIds = request.lines().stream().map(ButcherCardRequest.Line::recipeId).distinct().toList();
        Map<UUID, DeliRecipe> byId = recipes.findAllById(recipeIds).stream()
                .filter(recipe -> recipe.getStoreId().equals(storeId) && !recipe.isDeleted())
                .collect(Collectors.toMap(DeliRecipe::getId, Function.identity()));
        if (byId.size() != recipeIds.size()) {
            throw ApiException.badRequest("Nie znaleziono wyrobu w recepturach sklepu");
        }
        Map<UUID, List<DeliRecipeItem>> itemsByRecipe = recipeItems.findActive(recipeIds).stream()
                .collect(Collectors.groupingBy(DeliRecipeItem::getRecipeId));
        Map<String, DeliRecipeLink> linked = links.findActive(storeId).stream()
                .collect(Collectors.toMap(DeliRecipeLink::getNameKey, Function.identity(), (a, b) -> a));
        Set<UUID> productIds = new HashSet<>();
        itemsByRecipe.values().forEach(list -> list.forEach(item -> {
            DeliRecipeLink link = linked.get(item.getNameKey());
            if (link != null) {
                productIds.add(link.getProduct().getId());
            }
        }));
        Map<UUID, RawBatchRepository.CurrentBatch> current = current(storeId, productIds, request.productionDate());

        List<ButcherCardLine> lines = new ArrayList<>();
        for (ButcherCardRequest.Line requested : request.lines()) {
            DeliRecipe recipe = byId.get(requested.recipeId());
            List<DeliRecipeItem> items = itemsByRecipe.getOrDefault(recipe.getId(), List.of());
            BigDecimal factor = factor(recipe, items, requested.quantity());
            List<ButcherCardItem> usage = new ArrayList<>();
            for (DeliRecipeItem item : items) {
                DeliRecipeLink link = linked.get(item.getNameKey());
                Product product = link == null ? null : link.getProduct();
                RawBatchRepository.CurrentBatch batch = product == null ? null : current.get(product.getId());
                usage.add(new ButcherCardItem(item.getName(), RecipeAnomalies.isRawMeat(item.getNameKey()),
                        item.getQuantity().multiply(factor).setScale(4, RoundingMode.HALF_UP), item.getUnit(),
                        product, batch == null ? null : batch.getBatchNumber()));
            }
            Integer number = recipe.getSourceNumber() != null ? recipe.getSourceNumber() : recipe.getCardCode();
            lines.add(new ButcherCardLine(recipe.getId(), recipe.getName(), number, requested.quantity(),
                    recipe.getBatchYield(),
                    requested.chamberTemperature() != null ? requested.chamberTemperature()
                            : recipe.getChamberTemperature(),
                    requested.coreTemperature() != null ? requested.coreTemperature() : recipe.getCoreTemperature(),
                    recipe.getTrialDays(), BATCH_DATE.format(request.productionDate()) + "/" + number,
                    recipe.getTrialDays() == null ? null : request.productionDate().plusDays(recipe.getTrialDays()),
                    usage));
        }
        return lines;
    }

    /**
     * Ile razy partia receptury: wyprodukowane ÷ ilość gotowego z partii; receptura bez ilości gotowego liczy się
     * tak, jakby gotowego było tyle, ile surowca mięsnego (a bez mięsa tyle, ile wszystkich składników).
     */
    private static BigDecimal factor(DeliRecipe recipe, List<DeliRecipeItem> items, BigDecimal produced) {
        BigDecimal base = recipe.getBatchYield();
        if (base == null || base.signum() <= 0) {
            base = kilograms(items.stream().filter(item -> RecipeAnomalies.isRawMeat(item.getNameKey())).toList());
        }
        if (base.signum() <= 0) {
            base = kilograms(items);
        }
        return base.signum() <= 0 ? BigDecimal.ZERO : produced.divide(base, 10, RoundingMode.HALF_UP);
    }

    private static BigDecimal kilograms(List<DeliRecipeItem> items) {
        BigDecimal sum = BigDecimal.ZERO;
        for (DeliRecipeItem item : items) {
            switch (item.getUnit()) {
                case "kg", "l" -> sum = sum.add(item.getQuantity());
                case "g", "ml" -> sum = sum.add(item.getQuantity().divide(BigDecimal.valueOf(1000), 6,
                        RoundingMode.HALF_UP));
                default -> {
                }
            }
        }
        return sum;
    }

    private Map<UUID, RawBatchRepository.CurrentBatch> current(UUID storeId, Collection<UUID> productIds,
            LocalDate day) {
        if (productIds.isEmpty()) {
            return Map.of();
        }
        return batches.findCurrent(storeId, productIds, day).stream()
                .collect(Collectors.toMap(RawBatchRepository.CurrentBatch::getProductId, Function.identity(),
                        (a, b) -> a));
    }

    private ButcherPdf.Register register(UUID storeId, ButcherCard card) {
        List<ButcherPdf.RegisterLine> lines = card.getLines().stream().map(line -> new ButcherPdf.RegisterLine(
                line.getSourceNumber() == null ? String.valueOf(line.getPosition())
                        : String.valueOf(line.getSourceNumber()),
                line.getName(), line.getProductionBatch(), line.getExpiryDate(), line.meatQuantity(),
                line.getProductQuantity(), line.getChamberTemperature(), line.getCoreTemperature(),
                usages(line.getItems(), true), usages(line.getItems(), false))).toList();
        return new ButcherPdf.Register(storeLabel(storeId), card.getProductionDate(), lines);
    }

    private static List<ButcherPdf.Usage> usages(List<ButcherCardItem> items, boolean meat) {
        return items.stream().filter(item -> item.isMeat() == meat)
                .map(item -> new ButcherPdf.Usage(item.getName(), item.getQuantity(), item.getUnit(),
                        item.getBatchNumber()))
                .toList();
    }

    private String storeLabel(UUID storeId) {
        return stores.findById(storeId).map(Store::getNumber).map(number -> "Sklep " + number).orElse("");
    }

    private ButcherCard find(UUID storeId, UUID id) {
        return cards.findByIdAndStoreId(id, storeId).orElseThrow(() -> ApiException.notFound("Nie znaleziono karty"));
    }
}
