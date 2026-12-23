package com.intermanage.backend.produceorder.component;

import java.math.BigDecimal;

import com.intermanage.backend.dataentry.component.Measure;
import com.intermanage.backend.produceorder.repository.ProduceSalesRepository;

/**
 * Jednostka artykułu w zamówieniu warzyw. Opakowania o znanej wadze liczą się w kilogramach ({@code factor} = waga
 * opakowania), żeby borówka 125 g i 250 g dały się dodać; bez wagi zostają sztuki.
 *
 * @param ean       kod bez zer z przodu albo {@code null}
 * @param weighed   sprzedawany na wagę
 * @param kilograms czy ilości rodzaju są w kg
 * @param factor    ile tej jednostki jest w sprzedanej jednostce artykułu
 * @param sold      sprzedawał się w okresie z historią zeszłego roku; bez tego to nowy artykuł
 */
public record ProduceArticle(String itm8, String ean, String name, String brand, BigDecimal stock, boolean active,
        boolean weighed, boolean kilograms, BigDecimal factor, boolean sold) {

    private static final BigDecimal MIN_PACK = new BigDecimal("0.010");
    private static final BigDecimal MAX_PACK = new BigDecimal("30");
    /** Od tylu kilogramów „zawartość” towaru z etykietą wagi to skrzynka od dostawcy, a nie sprzedawane opakowanie. */
    private static final BigDecimal CRATE = new BigDecimal("3");

    public static ProduceArticle of(ProduceSalesRepository.Article row) {
        boolean scale = isScaleCode(row.getEan()) && Measure.KG.equals(Measure.normalizeUnit(row.getUnit()));
        BigDecimal pack = pack(row);
        // Kilka pierwszych sprzedaży po równym kilogramie to jeszcze nie sztuki: grejpfrut ze skrzynki 7 kg.
        boolean weighed = row.getFractional() == null ? scale
                : row.getFractional() || scale && isLabelCode(row.getEan()) && pack != null && pack.compareTo(CRATE) >= 0;
        pack = weighed ? BigDecimal.ONE : pack;
        String ean = row.getEan() == null ? "" : row.getEan().strip().replaceFirst("^0+", "");
        return new ProduceArticle(row.getItm8(), ean.isEmpty() ? null : ean, row.getName(), row.getBrand(),
                row.getStock(),
                Boolean.TRUE.equals(row.getActive()), weighed, pack != null, pack != null ? pack : BigDecimal.ONE,
                row.getFractional() != null);
    }

    /** Waga opakowania z nazwy, a bez niej z kartoteki; 1 kg z kartoteki to zwykle wartość domyślna, nie waga. */
    private static BigDecimal pack(ProduceSalesRepository.Article row) {
        if (Measure.parse(row.getName()) != null) {
            return packKilograms(row.getName());
        }
        Measure catalog = Measure.of(row.getUnit(), row.getNetContent());
        return catalog != null && Measure.KG.equals(catalog.unit())
                && catalog.netContent().compareTo(BigDecimal.ONE) != 0 ? sensible(catalog.netContent()) : null;
    }

    /** Waga opakowania z nazwy albo {@code null}. */
    public static BigDecimal packKilograms(String name) {
        Measure named = Measure.parse(name);
        return named != null && Measure.KG.equals(named.unit()) ? sensible(named.netContent()) : null;
    }

    private static BigDecimal sensible(BigDecimal kilograms) {
        return kilograms.compareTo(MIN_PACK) >= 0 && kilograms.compareTo(MAX_PACK) <= 0 ? kilograms : null;
    }

    /** Pełny kod z etykiety wagi, z miejscem na wagę albo cenę. */
    private static boolean isLabelCode(String ean) {
        return ean.replaceFirst("^0+", "").matches("2[1-9][0-9]{10,11}");
    }

    /** Kod z etykiety wagi (21-29), też krótki z zerami z przodu. */
    private static boolean isScaleCode(String ean) {
        return ean != null && ean.replaceFirst("^0+", "").matches("2[1-9][0-9]+");
    }
}
