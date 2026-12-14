package com.intermanage.backend.pricecheck.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;

import com.intermanage.backend.pricecheck.dto.ArticleMarginReport.PromoSource;
import com.intermanage.backend.pricecheck.dto.ArticleMarginReport.PurchaseSource;

/**
 * Ceny na półce: artykuły, których dzisiejsza cena na kasie (promocja albo cena zwykła) łamie regułę sklepu. Artykuł
 * z gazetki trwającej dziś musi mieć cenę z gazetki, artykuł z cadencier co najmniej cenę cadencier, a pozostałe marżę
 * wymaganą na nomenklaturze ({@code minGap}: dopuszczalne odchylenie w punktach procentowych).
 * {@code cadencierNumber} / {@code cadencierFrom}: obowiązujący plik TOP (puste bez niego, wtedy cena cadencier z
 * kartoteki). {@code leafletMatching}: artykuły z gazetki z ceną zgodną z gazetką (nie są w raporcie),
 * {@code leafletWithoutPrice}: z gazetki bez ceny do porównania. {@code roundingAccepted}: artykuły z marżą poniżej
 * wymaganej tylko przez zaokrąglenie sklepu (cena z dobrą końcówką o jeden krok niżej, np. 25,99 zamiast 26,99), które
 * raport pomija. {@code excludedSuppliers}: dostawcy bez marży wymaganej
 * (z weryfikacji przyjęć, pomijani w regule marży), {@code excludedNomenclatures}, {@code skippedSuppliers}: własne
 * listy pomijanych tego raportu z liczbą pominiętych artykułów.
 */
public record ShelfPriceReport(
        LocalDate today,
        BigDecimal minGap,
        boolean marginsConfigured,
        String cadencierNumber,
        LocalDate cadencierFrom,
        int leafletMatching,
        int leafletWithoutPrice,
        int roundingAccepted,
        List<ReportSupplier> excludedSuppliers,
        List<String> excludedNomenclatures,
        int nomenclatureSkipped,
        List<ReportSupplier> skippedSuppliers,
        int supplierSkipped,
        List<ReportSupplier> suppliers,
        List<Item> items) {

    /** Złamana reguła: cena inna niż w gazetce, poniżej ceny cadencier albo marża poniżej wymaganej. */
    public enum Rule {
        LEAFLET, CADENCIER, MARGIN
    }

    /** Skąd jest cena cadencier: plik TOP albo CENA_CAD z kartoteki. */
    public enum CadencierSource {
        TOP, CATALOG
    }

    /**
     * Artykuł. {@code shelfPrice}: cena na kasie dziś ({@code promoPrice}, gdy trwa promocja, inaczej
     * {@code regularPrice}). {@code minimumPrice}: cena, którą artykuł powinien mieć (z gazetki, cadencier albo dająca
     * marżę wymaganą przy ostatniej cenie zakupu), {@code suggestedPrice}: ta cena po zaokrągleniu sklepu (tylko reguła
     * marży). {@code difference}: {@code minimumPrice − shelfPrice} brutto na sztuce (w gazetce ujemna, gdy na półce
     * jest drożej), {@code lostValue}: {@code difference × soldQuantity} (3 miesiące), tylko przy dodatniej różnicy.
     * {@code shelfMargin}: marża na cenie z półki (% od sprzedaży brutto), pusta bez ceny zakupu.
     */
    public record Item(
            String itm8,
            String ean,
            String name,
            String brand,
            String nomenclatureCode,
            String regionCode,
            String supplierCode,
            String supplierName,
            BigDecimal vatRate,
            Rule rule,
            BigDecimal shelfPrice,
            BigDecimal regularPrice,
            BigDecimal promoPrice,
            LocalDate promoFrom,
            LocalDate promoTo,
            PromoSource promoSource,
            BigDecimal purchasePrice,
            PurchaseSource purchaseSource,
            LocalDateTime lastPurchaseDate,
            BigDecimal shelfMargin,
            BigDecimal requiredMargin,
            BigDecimal minimumPrice,
            BigDecimal suggestedPrice,
            BigDecimal difference,
            CadencierSource cadencierSource,
            String cadencierNumber,
            /** Gazetka: numer (tydzień/rok) i okres pozycji. */
            String leafletNumber,
            LocalDate leafletFrom,
            LocalDate leafletTo,
            /** Sprzedana ilość w ostatnich 3 miesiącach (z bieżącym); {@code null} bez sprzedaży. */
            BigDecimal soldQuantity,
            BigDecimal lostValue) {
    }
}
