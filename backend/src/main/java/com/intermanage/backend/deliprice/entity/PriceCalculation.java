package com.intermanage.backend.deliprice.entity;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Function;

import org.hibernate.annotations.UuidGenerator;

import com.intermanage.backend.auth.entity.AppUser;
import com.intermanage.backend.common.component.Margin;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.store.entity.Store;

import jakarta.persistence.CascadeType;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.OrderBy;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

/**
 * Kalkulacja ceny gotowego wyrobu garmażeryjnego z kartoteki ({@link #getProduct()}): składniki z ilościami, na 1 kg
 * albo na cały przepis. Cena wyliczona daje z kosztu 1 kg marżę {@link #getMarkupPercent()} (docelową wyrobu albo
 * standardową {@value #MARKUP_PERCENT}%) liczoną od sprzedaży brutto jak w całym programie, w górę do ,99 zł; zamiast niej można ustawić
 * własną ({@link #getManualPrice()}). Ceny składników są zapamiętane ({@link PriceCalculationItem}). Kalkulacja bez
 * składników (automatyczny import) to wyrób bez przepisu: nie ma kosztu, a ceną jest cena z półki. Usunięcie to znacznik.
 */
@Entity
@Table(name = "price_calculations")
public class PriceCalculation {

    /** Standardowa marża od sprzedaży brutto. */
    public static final int MARKUP_PERCENT = 60;
    public static final short DEFAULT_VAT_RATE = 5;

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final BigDecimal CENT = new BigDecimal("0.01");

    @Id
    @UuidGenerator(style = UuidGenerator.Style.VERSION_7)
    private UUID id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "store_id", nullable = false, updatable = false)
    private Store store;

    /**
     * Gotowy wyrób, którego cenę liczymy; pusty, gdy wyrobu jeszcze nie ma w kartotece (nowy wyrób, liczony przed
     * założeniem) i w kalkulacjach sprzed powiązania z kartoteką.
     */
    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "product_id")
    private Product product;

    /** Nazwa wyrobu z kartoteki w chwili zapisu, a bez wyrobu z kartoteki nazwa wpisana w kreatorze. */
    @Column(nullable = false, length = 150)
    private String name;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 10)
    private CalculationMode mode;

    /** Ile kg wyrobu wychodzi z przepisu (tylko {@link CalculationMode#PER_BATCH}). */
    @Column(name = "batch_yield", precision = 12, scale = 3)
    private BigDecimal batchYield;

    /**
     * Wyrób na sztuki: ile sztuk wychodzi z 1 kg ({@link CalculationMode#PER_KG}) albo z całego przepisu; pusta = na
     * wagę. Koszt jednostki i ceny (wyliczona, własna, z półki) dotyczą wtedy sztuki.
     */
    @Column(name = "piece_count", precision = 12, scale = 3)
    private BigDecimal pieceCount;

    @Column(name = "vat_rate", nullable = false)
    private short vatRate = DEFAULT_VAT_RATE;

    @Column(name = "prices_refreshed_at")
    private Instant pricesRefreshedAt;

    /** Marża docelowa wyrobu zamiast standardowej; każde kolejne przeliczenie ceny (też odświeżenie) liczy z niej. */
    @Column(name = "target_markup_percent", precision = 5, scale = 2)
    private BigDecimal targetMarkup;

    /** Własna cena sprzedaży 1 kg zamiast wyliczonej; idzie do eksportu. */
    @Column(name = "manual_price", precision = 10, scale = 2)
    private BigDecimal manualPrice;

    /** Receptura rzeźni, z której ta kalkulacja powstaje (zmienia się tylko z receptury); pusta w garmażu. */
    @Column(name = "recipe_id")
    private UUID recipeId;

    /** Czas pracy w minutach na cały przepis (przy składzie na 1 kg: na 1 kg); pusty = bez kosztu pracy. */
    @Column(name = "labor_minutes")
    private Integer laborMinutes;

    /** Stawka za godzinę pracy w zł. */
    @Column(name = "labor_rate", precision = 10, scale = 2)
    private BigDecimal laborRate;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "manual_price_set_by")
    private AppUser manualPriceSetBy;

    @Column(name = "manual_price_set_at")
    private Instant manualPriceSetAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "created_by", updatable = false)
    private AppUser createdBy;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private AppUser updatedBy;

    @Column(name = "updated_at", nullable = false)
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "deleted_by")
    private AppUser deletedBy;

    @Column(name = "deleted_at")
    private Instant deletedAt;

    @OneToMany(mappedBy = "calculation", cascade = CascadeType.ALL, orphanRemoval = true)
    @OrderBy("position")
    private List<PriceCalculationItem> items = new ArrayList<>();

    protected PriceCalculation() {
    }

    public PriceCalculation(Store store, AppUser createdBy) {
        this.store = store;
        this.createdBy = createdBy;
    }

    @PrePersist
    void onCreate() {
        createdAt = Instant.now();
        updatedAt = createdAt;
        pricesRefreshedAt = createdAt;
    }

    public record Ingredient(Product product, BigDecimal quantity) {
    }

    /** Ceny składników, które już są w kalkulacji - przy zapisie zostają, nowe składniki dostają aktualną cenę. */
    public Map<UUID, IngredientPrice> currentPrices() {
        Map<UUID, IngredientPrice> prices = new HashMap<>();
        items.forEach(item -> prices.put(item.getProduct().getId(), item.price()));
        return prices;
    }

    /**
     * Nowa treść z kreatora; składniki zastępują poprzednie, w podanej kolejności. {@code prices} to ceny po id
     * produktu (zapamiętane dla znanych składników, aktualne dla nowych). Stare składniki trzeba wcześniej usunąć
     * ({@link #clearItems}) i zapisać, bo ten sam produkt może być w kalkulacji tylko raz.
     */
    public void update(Product product, CalculationMode mode, BigDecimal batchYield, short vatRate,
            List<Ingredient> ingredients, Map<UUID, IngredientPrice> prices, AppUser by) {
        update(product, null, mode, batchYield, vatRate, ingredients, prices, by);
    }

    /**
     * Jak {@link #update(Product, CalculationMode, BigDecimal, short, List, Map, AppUser)}, ale wyrób może jeszcze
     * nie być w kartotece: wtedy {@code product} jest pusty, a kalkulacja nosi podaną nazwę {@code newName}.
     */
    public void update(Product product, String newName, CalculationMode mode, BigDecimal batchYield, short vatRate,
            List<Ingredient> ingredients, Map<UUID, IngredientPrice> prices, AppUser by) {
        this.product = product;
        this.name = product == null ? newName
                : product.getName() != null ? product.getName() : "ITM8 " + product.getItm8();
        this.mode = mode;
        this.batchYield = mode == CalculationMode.PER_BATCH ? batchYield : null;
        this.vatRate = vatRate;
        items.clear();
        for (int i = 0; i < ingredients.size(); i++) {
            Ingredient ingredient = ingredients.get(i);
            items.add(new PriceCalculationItem(this, ingredient.product(), i, ingredient.quantity(),
                    prices.getOrDefault(ingredient.product().getId(), IngredientPrice.NONE)));
        }
        updatedBy = by;
        updatedAt = Instant.now();
    }

    /** Nowy wyrób dostał artykuł w kartotece: skład i ceny zostają. */
    public void linkProduct(Product product) {
        this.product = product;
        this.name = product.getName() != null ? product.getName() : "ITM8 " + product.getItm8();
        this.updatedAt = Instant.now();
    }

    /** Koszt pracy: czas i stawka razem albo nic. */
    public void setLabor(Integer minutes, BigDecimal rate) {
        boolean both = minutes != null && minutes > 0 && rate != null && rate.signum() > 0;
        this.laborMinutes = both ? minutes : null;
        this.laborRate = both ? rate : null;
    }

    public void setPieceCount(BigDecimal pieceCount) {
        this.pieceCount = pieceCount;
    }

    public void setRecipeId(UUID recipeId) {
        this.recipeId = recipeId;
    }

    public void clearItems() {
        items.clear();
    }

    public void setTargetMarkup(BigDecimal targetMarkup) {
        this.targetMarkup = targetMarkup;
    }

    /** Własna cena sprzedaży albo powrót do wyliczonej ({@code null}); ta sama cena nie zmienia autora. */
    public void setManualPrice(BigDecimal price, AppUser by) {
        if (price == null ? manualPrice == null : manualPrice != null && price.compareTo(manualPrice) == 0) {
            return;
        }
        manualPrice = price;
        manualPriceSetBy = price == null ? null : by;
        manualPriceSetAt = price == null ? null : Instant.now();
    }

    /** "Odśwież ceny": każdy składnik dostaje aktualną cenę (ostatnia dostawa albo kartoteka). */
    public void refreshPrices(Function<Product, IngredientPrice> prices) {
        items.forEach(item -> item.setPrice(prices.apply(item.getProduct())));
        pricesRefreshedAt = Instant.now();
    }

    /** Suma kosztów składników, które mają cenę, i pracy. */
    public BigDecimal getTotalCost() {
        return rawTotal().setScale(2, RoundingMode.HALF_UP);
    }

    /** Koszt 1 kg wyrobu: przy składzie na 1 kg to suma, przy całym przepisie suma podzielona przez wydajność. */
    public BigDecimal getCostPerKg() {
        BigDecimal perKg = rawCostPerKg();
        return perKg == null ? null : perKg.setScale(2, RoundingMode.HALF_UP);
    }

    /** Koszt sprzedawanej jednostki: sztuki, gdy wyrób jest na sztuki, inaczej 1 kg. */
    public BigDecimal getUnitCost() {
        BigDecimal cost = perUnit(rawTotal());
        return cost == null ? null : cost.setScale(2, RoundingMode.HALF_UP);
    }

    /** Średnia waga sztuki w kg; pusta przy wyrobie na wagę. */
    public BigDecimal getPieceWeight() {
        BigDecimal weight = mode == CalculationMode.PER_BATCH ? batchYield : BigDecimal.ONE;
        return pieceCount == null || weight == null ? null : weight.divide(pieceCount, 3, RoundingMode.HALF_UP);
    }

    /** Cena sprzedaży 1 kg (wyrób na sztuki: sztuki) do eksportu: własna, a bez niej wyliczona; wyrób bez przepisu zostaje przy cenie z półki. */
    public BigDecimal getSalePrice() {
        if (manualPrice != null) {
            return manualPrice;
        }
        return items.isEmpty() && product != null ? product.getSalePrice() : getCalculatedPrice();
    }

    /**
     * Wyliczona cena sprzedaży brutto 1 kg (wyrób na sztuki: sztuki): cena, przy której koszt daje marżę {@link #getMarkupPercent()} liczoną od
     * sprzedaży brutto (jak w całym programie, {@link Margin#salePrice}), zaokrąglona w górę
     * do ,99 zł (15,40 -> 15,99; 16,00 -> 16,99). Pusta, gdy nie ma kosztu.
     */
    public BigDecimal getCalculatedPrice() {
        return calculatedPrice(perUnit(rawTotal()));
    }

    /** Wyliczona cena, gdyby składniki miały podane ceny - podgląd "Odśwież ceny" bez zmiany kalkulacji. */
    public BigDecimal calculatedPriceWith(Function<Product, IngredientPrice> prices) {
        BigDecimal total = items.stream()
                .map(item -> {
                    BigDecimal unitCost = prices.apply(item.getProduct()).unitCost();
                    return unitCost == null ? null : unitCost.multiply(item.getQuantity());
                })
                .filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add);
        return calculatedPrice(perUnit(total.add(laborCost())));
    }

    private BigDecimal calculatedPrice(BigDecimal unitCost) {
        if (unitCost == null || unitCost.signum() <= 0) {
            return null;
        }
        // Marża jak w całym programie: od ceny sprzedaży brutto (Margin), nie narzut na koszt.
        BigDecimal gross = Margin.salePrice(unitCost, BigDecimal.valueOf(vatRate), getMarkupPercent(), 6,
                RoundingMode.HALF_UP);
        if (gross == null) {
            return null;
        }
        BigDecimal price = gross.setScale(0, RoundingMode.CEILING).subtract(CENT);
        return price.compareTo(gross) < 0 ? price.add(BigDecimal.ONE) : price;
    }

    /** Składniki bez ceny - koszt jest wtedy zaniżony. */
    public int getMissingPriceCount() {
        return (int) items.stream().filter(item -> item.getUnitCost() == null).count();
    }

    private BigDecimal rawCostPerKg() {
        return perKg(rawTotal());
    }

    private BigDecimal perUnit(BigDecimal total) {
        return pieceCount == null ? perKg(total) : total.divide(pieceCount, 6, RoundingMode.HALF_UP);
    }

    private BigDecimal perKg(BigDecimal total) {
        if (mode == CalculationMode.PER_BATCH) {
            return batchYield == null || batchYield.signum() <= 0 ? null
                    : total.divide(batchYield, 6, RoundingMode.HALF_UP);
        }
        return total;
    }

    /** Składniki i praca. */
    private BigDecimal rawTotal() {
        return items.stream().map(PriceCalculationItem::getCost).filter(Objects::nonNull)
                .reduce(BigDecimal.ZERO, BigDecimal::add).add(laborCost());
    }

    /** Koszt pracy: minuty / 60 * stawka; zero bez czasu albo stawki. */
    private BigDecimal laborCost() {
        if (laborMinutes == null || laborRate == null) {
            return BigDecimal.ZERO;
        }
        return laborRate.multiply(BigDecimal.valueOf(laborMinutes)).divide(BigDecimal.valueOf(60), 6,
                RoundingMode.HALF_UP);
    }

    /** Koszt pracy w zł (do kreatora i listy); pusty bez czasu albo stawki. */
    public BigDecimal getLaborCost() {
        return laborMinutes == null || laborRate == null ? null : laborCost().setScale(2, RoundingMode.HALF_UP);
    }

    public Integer getLaborMinutes() {
        return laborMinutes;
    }

    public BigDecimal getLaborRate() {
        return laborRate;
    }

    public UUID getRecipeId() {
        return recipeId;
    }

    public void markDeleted(AppUser by) {
        deletedAt = Instant.now();
        deletedBy = by;
    }

    public void restore() {
        deletedAt = null;
        deletedBy = null;
    }

    public UUID getId() {
        return id;
    }

    public Store getStore() {
        return store;
    }

    public Product getProduct() {
        return product;
    }

    public String getName() {
        return name;
    }

    public CalculationMode getMode() {
        return mode;
    }

    public BigDecimal getBatchYield() {
        return batchYield;
    }

    public BigDecimal getPieceCount() {
        return pieceCount;
    }

    public short getVatRate() {
        return vatRate;
    }

    public BigDecimal getTargetMarkup() {
        return targetMarkup;
    }

    /**
     * Czy marżę od sprzedaży brutto da się osiągnąć przy tej stawce VAT (marża &lt; 100 / (1 + VAT), np. przy 23% do
     * 81,3%); {@code null} = standardowa, zawsze osiągalna.
     */
    public static boolean markupReachable(BigDecimal markup, short vatRate) {
        return markup == null
                || Margin.salePrice(BigDecimal.ONE, BigDecimal.valueOf(vatRate), markup, 6, RoundingMode.HALF_UP) != null;
    }

    /** Komunikat, gdy {@link #markupReachable} nie przechodzi. */
    public static String unreachableMarkupMessage(short vatRate) {
        BigDecimal max = BigDecimal.valueOf(10_000).divide(BigDecimal.valueOf(100 + vatRate), 1, RoundingMode.DOWN);
        return "Marża od sprzedaży brutto przy VAT " + vatRate + "% musi być mniejsza niż "
                + max.toPlainString().replace('.', ',') + "%";
    }

    /** Marża od sprzedaży brutto, z którą liczy się cena: docelowa wyrobu, a bez niej standardowa. */
    public BigDecimal getMarkupPercent() {
        return targetMarkup != null ? targetMarkup : BigDecimal.valueOf(MARKUP_PERCENT);
    }

    public Instant getPricesRefreshedAt() {
        return pricesRefreshedAt;
    }

    public BigDecimal getManualPrice() {
        return manualPrice;
    }

    public AppUser getManualPriceSetBy() {
        return manualPriceSetBy;
    }

    public Instant getManualPriceSetAt() {
        return manualPriceSetAt;
    }

    public AppUser getUpdatedBy() {
        return updatedBy;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public Instant getDeletedAt() {
        return deletedAt;
    }

    public List<PriceCalculationItem> getItems() {
        return items;
    }

    public int getItemCount() {
        return items.size();
    }
}
