package com.intermanage.backend.basedelivery.service;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

import org.springframework.stereotype.Service;

import com.intermanage.backend.basedelivery.dto.BaseDeliveryLineResponse;
import com.intermanage.backend.basedelivery.dto.BaseDeliveryResponse;
import com.intermanage.backend.dataentry.component.Measure;
import com.intermanage.backend.dataentry.dto.CatalogProduct;
import com.intermanage.backend.intake.component.DepositMacro;
import com.intermanage.backend.product.entity.Product;
import com.intermanage.backend.product.entity.ProductCode;
import com.intermanage.backend.product.repository.ProductCodeRepository;
import com.intermanage.backend.product.repository.ProductRepository;
import com.intermanage.backend.salefix.component.SaleFixMacro;

/**
 * Karty artykułów dostawy z bazy do poprawy w Mercalys, ustalone z użytkownikiem 20.12.2026. Gotowe makra: kaucje jak
 * w przyjęciu dostaw i Wprowadzaniu danych ({@link DepositMacro}), Przejście na kasy jak w naprawie kart asystenta
 * ({@link SaleFixMacro}, tylko to pole). Jedno zlecenie {@code BASE_CARDS} z obiema częściami.
 * <ul>
 * <li>bon ma kaucję (PLA, PUS, SZK), a artykuł w kartotece nie ma żadnej (albo to nowy artykuł z CADBEZP, który
 * kaucji nie przenosi): PLA = 80 (PET), PUS = 70 (puszka), SZK = 1 (butelka zwrotna). Kaucja w kartotece przy bonie
 * bez kaucji zostaje;</li>
 * <li>artykuł zablokowany na kasie (Przejście na kasy 1): 4 (waga), gdy multikod priorytetowy sprzedaje na kg, inaczej
 * 2 (podać cenę). Rejony z lady ({@link #PLU_REGIONS}) zawsze 2, bo wagę daje etykieta z kodem PLU.</li>
 * </ul>
 */
@Service
public class BaseCardService {

    /** Kaucja z pliku bazy → kod z listy opakowań zwrotnych sklepu. */
    static final Map<String, Short> DEPOSITS = Map.of("PLA", (short) 80, "PUS", (short) 70, "SZK", (short) 1);
    /** Rejony z lady (ryby, mięso, sery, wędliny, drób): jak w naprawie kart z asystenta. */
    static final Set<String> PLU_REGIONS = Set.of("15", "24", "32", "33", "36", "46");
    static final int TILL_PRICE = 2;
    static final int TILL_SCALE = 4;
    /** Każde przejście poza blokadą: karta, którą ktoś już odblokował, zostaje bez zmian. */
    private static final List<Integer> NOT_BLOCKED = List.of(2, 3, 4);

    /** Kaucje (po EAN-ie) i odblokowanie na kasie (po ITM8). */
    public record Cards(List<DepositMacro.Item> deposits, List<SaleFixMacro.Item> tills) {

        public boolean isEmpty() {
            return deposits.isEmpty() && tills.isEmpty();
        }

        public int size() {
            return deposits.size() + tills.size();
        }

        /** Najpierw kaucje (nowe artykuły mają już kartę z CADBEZP), potem przejście na kasy i ceny na kasy. */
        public String macro() {
            StringBuilder macro = new StringBuilder();
            if (!deposits.isEmpty()) {
                macro.append(DepositMacro.build(deposits));
            }
            if (!tills.isEmpty()) {
                macro.append(SaleFixMacro.build(tills, List.of()));
            }
            return macro.toString();
        }
    }

    private final ProductRepository products;
    private final ProductCodeRepository codes;

    public BaseCardService(ProductRepository products, ProductCodeRepository codes) {
        this.products = products;
        this.codes = codes;
    }

    /** Karty całego dokumentu (wszystkie nośniki), po jednej na artykuł. */
    public Cards cards(UUID storeId, BaseDeliveryResponse delivery) {
        Set<String> itm8s = delivery.lines().stream().map(BaseDeliveryLineResponse::product)
                .filter(product -> product != null && !product.draft() && product.itm8() != null)
                .map(CatalogProduct::itm8).collect(Collectors.toSet());
        Map<String, Product> catalog = itm8s.isEmpty() ? Map.of()
                : products.findByStoreIdAndItm8In(storeId, itm8s).stream()
                        .collect(Collectors.toMap(Product::getItm8, Function.identity(), (a, b) -> a));
        Map<String, String> priorityUnits = new LinkedHashMap<>();
        if (!itm8s.isEmpty()) {
            for (ProductCode code : codes.findCurrentByItm8s(storeId, itm8s)) {
                if (code.isPrio() && code.getSaleUnit() != null) {
                    priorityUnits.putIfAbsent(code.getItm8(), code.getSaleUnit());
                }
            }
        }
        Map<String, DepositMacro.Item> deposits = new LinkedHashMap<>();
        List<SaleFixMacro.Item> tills = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        for (BaseDeliveryLineResponse line : delivery.lines()) {
            CatalogProduct found = line.product();
            Short deposit = DEPOSITS.get(line.deposit() == null ? "" : line.deposit().strip().toUpperCase());
            if (found == null || found.draft()) {
                // Nowy artykuł: kartę zakłada CADBEZP (bez kaucji) jeszcze przed tym etapem. Szkic z CADBEZP to ten sam
                // nowy artykuł: po makrze plików trafia do bazy równolegle z tym etapem, więc kaucja nie zależy od tego,
                // co było pierwsze.
                if (deposit != null && BaseDeliveryRunService.newArticle(line.ean())) {
                    deposits.putIfAbsent(line.ean(), new DepositMacro.Item(line.ean(), deposit));
                }
                continue;
            }
            Product product = catalog.get(found.itm8());
            if (product == null || !seen.add(product.getItm8())) {
                continue;
            }
            String ean = found.catalogEan() != null && !found.catalogEan().isBlank() ? found.catalogEan()
                    : product.getEan() != null ? product.getEan() : line.ean();
            if (ean == null || ean.isBlank()) {
                continue;
            }
            if (deposit != null && (product.getDepositCode() == null || product.getDepositCode() == 0)) {
                deposits.putIfAbsent(ean, new DepositMacro.Item(ean, deposit));
            }
            if (product.isTillBlocked()) {
                int till = tillCode(product, priorityUnits.get(product.getItm8()));
                // Tylko Przejście na kasy: bez rodzaju sprzedaży, jednostki, VAT-u i multikodów.
                tills.add(new SaleFixMacro.Item(product.getItm8(), ean, product.getName(), true, null, null, null,
                        till, NOT_BLOCKED, null, true, List.of()));
            }
        }
        return new Cards(List.copyOf(deposits.values()), tills);
    }

    /**
     * Przejście zamiast blokady: lada zawsze {@value #TILL_PRICE}; kg na multikodzie priorytetowym
     * {@value #TILL_SCALE}. Bez kodu priorytetowego w multikodach decyduje karta (kg i sprzedaż tradycyjna).
     */
    static int tillCode(Product product, String priorityUnit) {
        if (product.getRegionCode() != null && PLU_REGIONS.contains(product.getRegionCode().strip())) {
            return TILL_PRICE;
        }
        boolean kg = priorityUnit != null ? "kg".equalsIgnoreCase(priorityUnit.strip())
                : Measure.KG.equals(Measure.normalizeUnit(product.getUnit())) && product.getSaleUnitCode() != null
                        && product.getSaleUnitCode() == 2;
        return kg ? TILL_SCALE : TILL_PRICE;
    }
}
