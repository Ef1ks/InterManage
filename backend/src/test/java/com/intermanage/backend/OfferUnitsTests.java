package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.intermanage.backend.offer.component.OfferUnits;
import com.intermanage.backend.offer.component.OfferUnits.Units;

/** Przeliczenie cen na sztuki na nazwach i cenach z prawdziwej oferty hurtowni (20.12.2026). */
class OfferUnitsTests {

    /** {@code cost}: cena hurtowni za nasz artykuł, {@code pieces}: ile sztuk ma nasz artykuł. */
    @ParameterizedTest
    @CsvSource(quoteCharacter = '"', value = {
            // Sztuka z rozbitego wielopaku, my mamy wielopak.
            "Piwo Łomża Jasne Puszka /4*0.5L/ 5.7%, szt., 2.44, 24, 12.29, PIWO LOMZA JASNE 4X0.5L PUSZKA, 9.76, 4",
            "Jacobs Latte Matcha Vanilia 14.5 A'8 - JDE, szt., 1.21, 40, 7.10, JACOBS MATCHA VANILLA 8X14.5G, 9.68, 8",
            "LULA Chusteczki 72szt. A'3+1 Gratis, szt., 3.25, 12, 12.51, LULA CHUST.NAWILZ., 13.00, 4",
            // Ta sama jednostka, ale my też mamy pojedyncze sztuki.
            "Piwo Tatra Jasne Puszka /4*0.5L/ 6%, szt., 2.49, 24, 3.04, PIWO TATRA 0.5L PUSZ, 2.49, 1",
            "Gillette Maszynka Blue II Plus A'48, szt., 1.87, 96, 3.99, MASZYNKA BLUE 2 PLUS 1SZT, 1.87, 1",
            // Zbiorcze opakowanie wobec naszej sztuki.
            "Delecta Aromat Rumowy 12G A'24, szt, 26.16, 1, 1.32, AROMAT RUMOWY 12G A'24, 1.09, 1",
            "Torba Uniwersalna T1 100*160*60Mm A'10, szt, 14.65, 1, 1.64, TORBA OZDOBNA T1, 1.47, 1",
            // Liczba w nazwie, ale opakowanie to jeden artykuł u obu.
            "Jajka Świeże/M/A'10. - MIRR, szt, 8.75, 1, 8.75, JAJKA SWIEZE M 10SZT, 8.75, 1",
            "Rękawice Nitrylowe S A'100, szt, 19.10, 1, 11.14, 100REKAW.NITR., 19.10, 1",
            // Worek liczony za kilogram i prawdziwa wyprzedaż.
            "Tabletki Solne Worek/Luz/ /opak 25kg/, kg, 2.49, 25, 36.50, TABLETKI AQUA PRO OPAK 25KG, 62.25, 1",
            "Zott Protein Shot Kawa 4x100ML.TOP, szt, 2.99, 6, 7.99, PROTEIN SHOT KAWA 4X100ML, 2.99, 1",
            "Papier Ksero A4 80g, szt, 14.00, 1, 15.00, PAPIER KSERO, 14.00, 1",
            // Towar, którego nikt nie zna: liczy się tylko wyraźne A'50.
            "Długopis Candy Mix A'50 - Toma, szt, 34.50, 1, , , 0.69, 1",
            "Chusteczki 72 szt, szt, 4.50, 1, , , 4.50, 1"})
    void convertsWholesalePriceToArticlePieces(String name, String unit, BigDecimal price, BigDecimal pack,
            BigDecimal purchase, String article, BigDecimal cost, int pieces) {
        Units units = OfferUnits.resolve(name, unit, price, pack, purchase,
                article == null ? List.of() : List.of(article));
        assertThat(price.multiply(units.factor()).setScale(2, RoundingMode.HALF_UP)).isEqualByComparingTo(cost);
        assertThat(units.articlePieces()).isEqualTo(pieces);
    }
}
