package com.intermanage.backend.intake.component;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Towar paczkowany zafakturowany na kilogramy (OSM Śrem: „Ser smaż.200g paletka” 2,400 kg po 28,35 zł/kg to 12 paczek po
 * 5,67 zł). Sklep przyjmuje go na sztuki: sztuk jest tyle, ile waga z faktury mieści wag jednej paczki.
 */
public final class WeightInvoiced {

    /** Odchyłka od całkowitej liczby paczek (waga na fakturze ma 3 miejsca po przecinku). */
    private static final BigDecimal PIECE_TOLERANCE = new BigDecimal("0.02");
    /** Cena paczki po przeliczeniu może się różnić od ostatnich dostaw najwyżej tyle razy. */
    private static final double MAX_RATIO = 1.6;

    /** {@code confirmed}: cena paczki zgadza się z ceną odniesienia; bez niej przeliczenie jest do sprawdzenia. */
    public record Pieces(BigDecimal quantity, BigDecimal unitNet, boolean confirmed) {
    }

    private WeightInvoiced() {
    }

    /**
     * Sztuki z wagi; {@code null}, gdy waga nie dzieli się na całe paczki albo cena odniesienia mówi, że faktura podaje
     * już cenę paczki (jednostka „kg” wpisana przez pomyłkę).
     *
     * @param content waga paczki w kg
     * @param net wartość netto pozycji (może jej nie być)
     * @param reference cena zakupu paczki z ostatnich dostaw albo kartoteki (może jej nie być)
     */
    public static Pieces pieces(BigDecimal kilograms, BigDecimal pricePerKg, BigDecimal net, BigDecimal content,
            BigDecimal reference) {
        if (kilograms == null || pricePerKg == null || content == null || kilograms.signum() <= 0
                || pricePerKg.signum() <= 0 || content.signum() <= 0 || content.compareTo(BigDecimal.ONE) == 0) {
            return null;
        }
        BigDecimal exact = kilograms.divide(content, 6, RoundingMode.HALF_UP);
        BigDecimal count = exact.setScale(0, RoundingMode.HALF_UP);
        if (count.signum() <= 0 || exact.subtract(count).abs().compareTo(PIECE_TOLERANCE) > 0) {
            return null;
        }
        BigDecimal value = net != null && net.signum() > 0 ? net : kilograms.multiply(pricePerKg);
        BigDecimal price = value.divide(count, 8, RoundingMode.HALF_UP).stripTrailingZeros();
        if (price.scale() < 2) {
            price = price.setScale(2);
        }
        if (reference == null || reference.signum() <= 0) {
            return new Pieces(count, price, false);
        }
        double converted = distance(price, reference);
        return converted <= Math.log(MAX_RATIO) && converted < distance(pricePerKg, reference)
                ? new Pieces(count, price, true) : null;
    }

    private static double distance(BigDecimal price, BigDecimal reference) {
        return Math.abs(Math.log(price.doubleValue() / reference.doubleValue()));
    }
}
