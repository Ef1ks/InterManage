package com.intermanage.backend.delirecipe.component;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Component;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.deliprice.component.IngredientPricing;
import com.intermanage.backend.deliprice.dto.PriceCalculationSummary;
import com.intermanage.backend.deliprice.dto.PriceProductResponse;
import com.intermanage.backend.deliprice.entity.CalculationMode;
import com.intermanage.backend.deliprice.entity.IngredientPrice;
import com.intermanage.backend.deliprice.entity.PriceCalculation;
import com.intermanage.backend.deliprice.entity.PriceCalculationItem;
import com.intermanage.backend.deliprice.mapper.PriceCalculationMapper;
import com.intermanage.backend.deliprice.repository.PriceCalculationRepository;
import com.intermanage.backend.delirecipe.entity.DeliRecipe;
import com.intermanage.backend.delirecipe.entity.DeliRecipeItem;
import com.intermanage.backend.delirecipe.entity.DeliRecipeLink;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.store.repository.StoreRepository;

/**
 * Receptura rzeźni prowadzi swoją kalkulację w Kalkulatorze cen: gdy nazwa wyrobu jest przypięta do artykułu
 * z kartoteki, kalkulacja tego artykułu (skład na cały przepis, wydajność = ilość gotowego z partii) ma składniki
 * przypięte do artykułów, marżę, VAT, własną cenę i koszt pracy z receptury. Składniki bez artykułu czekają na
 * przypięcie i do kosztu nie wchodzą. Ceny znanych składników zostają jak w kalkulatorze (zmienia je "Odśwież ceny"),
 * nowe dostają aktualną cenę. Wyrób bez artykułu albo usunięta receptura = kalkulacja ze znacznikiem usunięcia.
 */
@Component
public class RecipeCalculations {

    private final PriceCalculationRepository calculations;
    private final StoreRepository stores;
    private final IngredientPricing pricing;
    private final PriceCalculationMapper mapper;

    public RecipeCalculations(PriceCalculationRepository calculations, StoreRepository stores,
            IngredientPricing pricing, PriceCalculationMapper mapper) {
        this.calculations = calculations;
        this.stores = stores;
        this.pricing = pricing;
        this.mapper = mapper;
    }

    /** Aktywna kalkulacja receptury albo {@code null}. */
    public PriceCalculation current(DeliRecipe recipe) {
        if (recipe.getId() == null) {
            return null;
        }
        return calculations.findByRecipe(recipe.getStoreId(), recipe.getId()).stream()
                .filter(calculation -> calculation.getDeletedAt() == null).findFirst().orElse(null);
    }

    public PriceCalculationSummary summary(PriceCalculation calculation) {
        return calculation == null ? null : mapper.toSummary(calculation);
    }

    /**
     * Cena składników receptury do edytora, po id produktu: zapamiętana w kalkulacji, a dla składnika spoza niej
     * aktualna (ostatnia dostawa albo kartoteka).
     */
    public Map<UUID, PriceProductResponse> prices(UUID storeId, PriceCalculation calculation, List<Product> products) {
        Map<UUID, PriceProductResponse> result = new HashMap<>();
        if (calculation != null) {
            for (PriceCalculationItem item : calculation.getItems()) {
                result.put(item.getProduct().getId(), mapper.toResponse(item));
            }
        }
        List<Product> missing = products.stream().filter(product -> !result.containsKey(product.getId()))
                .distinct().toList();
        Map<UUID, IngredientPrice> current = pricing.current(storeId, missing);
        for (Product product : missing) {
            result.put(product.getId(),
                    mapper.toSearchResult(product, current.getOrDefault(product.getId(), IngredientPrice.NONE)));
        }
        return result;
    }

    /**
     * Ustawia kalkulację receptury po zmianie receptury albo przypięć. Zwraca uwagę dla edytora (artykuł wyrobu ma
     * już kalkulację innej receptury) albo {@code null}.
     */
    public String sync(DeliRecipe recipe, List<DeliRecipeItem> items, Map<String, DeliRecipeLink> linked, AppUser by) {
        List<PriceCalculation> history = calculations.findByRecipe(recipe.getStoreId(), recipe.getId());
        PriceCalculation own = history.stream().filter(c -> c.getDeletedAt() == null).findFirst()
                .orElse(history.isEmpty() ? null : history.getFirst());
        DeliRecipeLink finishedLink = recipe.isDeleted() ? null : linked.get(recipe.getNameKey());
        if (finishedLink == null) {
            if (own != null && own.getDeletedAt() == null) {
                own.markDeleted(by);
            }
            return null;
        }
        Product finished = finishedLink.getProduct();

        PriceCalculation calculation = own;
        if (calculation == null || calculation.getProduct() == null
                || !calculation.getProduct().getId().equals(finished.getId())) {
            PriceCalculation other = calculations.findActiveForProduct(recipe.getStoreId(), finished.getId()).stream()
                    .filter(c -> own == null || !c.getId().equals(own.getId())).findFirst().orElse(null);
            if (other != null && other.getRecipeId() != null && !other.getRecipeId().equals(recipe.getId())) {
                if (own != null && own.getDeletedAt() == null) {
                    own.markDeleted(by);
                }
                return "Artykuł " + finished.getName() + " ma już kalkulację z innej receptury, więc cena tej "
                        + "receptury nie trafia do Kalkulatora cen";
            }
            if (other != null) {
                // Kalkulacja garmażu tego artykułu przechodzi pod recepturę (receptura ma jedną kalkulację).
                if (own != null && own.getDeletedAt() == null) {
                    own.markDeleted(by);
                }
                calculation = other;
            } else if (calculation == null) {
                calculation = new PriceCalculation(stores.getReferenceById(recipe.getStoreId()), by);
            }
        }
        if (calculation.getDeletedAt() != null) {
            calculation.restore();
        }

        Map<UUID, Product> products = new LinkedHashMap<>();
        Map<UUID, BigDecimal> quantities = new LinkedHashMap<>();
        for (DeliRecipeItem item : items) {
            DeliRecipeLink link = linked.get(item.getNameKey());
            if (link == null) {
                continue;
            }
            Product product = link.getProduct();
            BigDecimal quantity = costQuantity(item.getQuantity(), item.getUnit(), product);
            if (quantity == null) {
                continue;
            }
            products.put(product.getId(), product);
            quantities.merge(product.getId(), quantity, BigDecimal::add);
        }
        List<PriceCalculation.Ingredient> ingredients = new ArrayList<>();
        quantities.forEach((id, quantity) -> {
            BigDecimal scaled = quantity.setScale(3, RoundingMode.HALF_UP);
            if (scaled.signum() > 0) {
                ingredients.add(new PriceCalculation.Ingredient(products.get(id), scaled));
            }
        });

        Map<UUID, IngredientPrice> known = calculation.currentPrices();
        if (calculation.getId() != null) {
            // Ten sam produkt może być w kalkulacji raz: stare składniki znikają przed nowymi.
            calculation.clearItems();
            calculations.flush();
        }
        Map<UUID, IngredientPrice> prices = new HashMap<>(known);
        prices.putAll(pricing.current(recipe.getStoreId(),
                ingredients.stream().map(PriceCalculation.Ingredient::product)
                        .filter(product -> !known.containsKey(product.getId())).toList()));
        calculation.update(finished, CalculationMode.PER_BATCH, recipe.getBatchYield(), recipe.getVatRate(),
                ingredients, prices, by);
        calculation.setPieceCount(null);
        calculation.setTargetMarkup(recipe.getTargetMarkup());
        calculation.setManualPrice(recipe.getManualPrice(), by);
        calculation.setLabor(recipe.getLaborMinutes(), recipe.getLaborRate());
        calculation.setRecipeId(recipe.getId());
        calculations.save(calculation);
        return null;
    }

    /**
     * Ilość składnika w jednostce ceny artykułu (kg, l, szt.): gramy i mililitry przez 1000, kilogramy na sztuki
     * i odwrotnie przez wagę sztuki z kalkulatora. {@code null}, gdy jednostek nie da się przeliczyć.
     */
    public static BigDecimal costQuantity(BigDecimal quantity, String unit, Product product) {
        if (quantity == null || unit == null) {
            return null;
        }
        String base;
        BigDecimal factor = BigDecimal.ONE;
        switch (unit) {
            case "kg" -> base = "kg";
            case "g" -> {
                base = "kg";
                factor = new BigDecimal("0.001");
            }
            case "l" -> base = "l";
            case "ml" -> {
                base = "l";
                factor = new BigDecimal("0.001");
            }
            case "szt" -> base = "szt";
            default -> {
                return null;
            }
        }
        BigDecimal amount = quantity.multiply(factor);
        String cost = product.getCostUnit().toLowerCase(Locale.ROOT).replace(".", "").strip();
        if (cost.equals(base)) {
            return amount;
        }
        BigDecimal pieceWeight = product.getPieceWeight();
        boolean weighed = pieceWeight != null && pieceWeight.signum() > 0;
        if (cost.equals("szt") && base.equals("kg") && weighed) {
            return amount.divide(pieceWeight, 6, RoundingMode.HALF_UP);
        }
        if (cost.equals("kg") && base.equals("szt") && weighed) {
            return amount.multiply(pieceWeight);
        }
        return null;
    }
}
