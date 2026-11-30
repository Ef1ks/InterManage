package com.intermanage.backend.delirecipe.mapper;

import java.util.List;

import org.mapstruct.Mapper;
import org.mapstruct.Mapping;

import com.intermanage.backend.deliprice.dto.PriceCalculationSummary;
import com.intermanage.backend.deliprice.dto.PriceProductResponse;
import com.intermanage.backend.delirecipe.dto.IngredientResponse;
import com.intermanage.backend.delirecipe.dto.RecipeArticle;
import com.intermanage.backend.delirecipe.dto.RecipeItemResponse;
import com.intermanage.backend.delirecipe.dto.RecipeProduct;
import com.intermanage.backend.delirecipe.dto.RecipeResponse;
import com.intermanage.backend.delirecipe.dto.RecipeSummary;
import com.intermanage.backend.delirecipe.entity.DeliRecipe;
import com.intermanage.backend.delirecipe.entity.DeliRecipeItem;
import com.intermanage.backend.delirecipe.entity.DeliRecipeLink;
import com.intermanage.backend.product.entity.Product;

@Mapper
public interface DeliRecipeMapper {

    @Mapping(target = "linkId", source = "id")
    @Mapping(target = "productId", source = "product.id")
    @Mapping(target = "itm8", source = "product.itm8")
    @Mapping(target = "ean", source = "product.ean")
    @Mapping(target = "name", source = "product.name")
    @Mapping(target = "brand", source = "product.brand")
    @Mapping(target = "salePrice", source = "product.salePrice")
    RecipeArticle toArticle(DeliRecipeLink link);

    RecipeProduct toProduct(Product product);

    List<RecipeProduct> toProducts(List<Product> products);

    @Mapping(target = "id", source = "item.id")
    @Mapping(target = "name", source = "item.name")
    @Mapping(target = "quantity", source = "item.quantity")
    @Mapping(target = "unit", source = "item.unit")
    @Mapping(target = "article", source = "link")
    @Mapping(target = "anomaly", source = "anomaly")
    @Mapping(target = "price", source = "price")
    RecipeItemResponse toItem(DeliRecipeItem item, DeliRecipeLink link, String anomaly, PriceProductResponse price);

    @Mapping(target = "id", source = "recipe.id")
    @Mapping(target = "name", source = "recipe.name")
    @Mapping(target = "sourceNumber", source = "recipe.sourceNumber")
    @Mapping(target = "cardCode", source = "recipe.cardCode")
    @Mapping(target = "onForm", source = "recipe.onForm")
    @Mapping(target = "batchYield", source = "recipe.batchYield")
    @Mapping(target = "chamberTemperature", source = "recipe.chamberTemperature")
    @Mapping(target = "coreTemperature", source = "recipe.coreTemperature")
    @Mapping(target = "trialDays", source = "recipe.trialDays")
    @Mapping(target = "itemCount", source = "itemCount")
    @Mapping(target = "unlinkedItemCount", source = "unlinkedItemCount")
    @Mapping(target = "anomalyCount", source = "anomalyCount")
    @Mapping(target = "article", source = "link")
    RecipeSummary toSummary(DeliRecipe recipe, DeliRecipeLink link, int itemCount, int unlinkedItemCount,
            int anomalyCount);

    @Mapping(target = "id", source = "recipe.id")
    @Mapping(target = "name", source = "recipe.name")
    @Mapping(target = "sourceNumber", source = "recipe.sourceNumber")
    @Mapping(target = "cardCode", source = "recipe.cardCode")
    @Mapping(target = "onForm", source = "recipe.onForm")
    @Mapping(target = "batchYield", source = "recipe.batchYield")
    @Mapping(target = "chamberTemperature", source = "recipe.chamberTemperature")
    @Mapping(target = "coreTemperature", source = "recipe.coreTemperature")
    @Mapping(target = "mercalysFactor", source = "recipe.mercalysFactor")
    @Mapping(target = "trialDays", source = "recipe.trialDays")
    @Mapping(target = "updatedAt", source = "recipe.updatedAt")
    @Mapping(target = "article", source = "link")
    @Mapping(target = "items", source = "items")
    @Mapping(target = "vatRate", source = "recipe.vatRate")
    @Mapping(target = "targetMarkup", source = "recipe.targetMarkup")
    @Mapping(target = "manualPrice", source = "recipe.manualPrice")
    @Mapping(target = "laborMinutes", source = "recipe.laborMinutes")
    @Mapping(target = "laborRate", source = "recipe.laborRate")
    @Mapping(target = "calculation", source = "calculation")
    @Mapping(target = "calculationNote", source = "calculationNote")
    RecipeResponse toResponse(DeliRecipe recipe, DeliRecipeLink link, List<RecipeItemResponse> items,
            PriceCalculationSummary calculation, String calculationNote);

    @Mapping(target = "nameKey", source = "nameKey")
    @Mapping(target = "name", source = "name")
    @Mapping(target = "recipeCount", source = "recipeCount")
    @Mapping(target = "article", source = "link")
    IngredientResponse toIngredient(String nameKey, String name, int recipeCount, DeliRecipeLink link);
}
