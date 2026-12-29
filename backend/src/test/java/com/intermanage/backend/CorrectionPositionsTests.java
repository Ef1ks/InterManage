package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.ksef.component.KsefInvoiceReader.LineCodes;
import com.intermanage.backend.supplierreturn.component.CorrectionPositions;

/** Ile towaru oddaje korekta z KSeF: z wierszami „przed korektą”, z samymi różnicami i przy zmianie samej ceny. */
class CorrectionPositionsTests {

    @Test
    void returnsDifferenceAndSkipsRepeatedArticles() {
        List<CorrectionPositions.Position> positions = CorrectionPositions.of(List.of(
                line("1", true, "5900000000001", "MASLO", "10", "5"),
                line("1", false, "5900000000001", "MASLO", "7", "5"),
                line("2", false, "5900000000002", "MLEKO", "12", "3")));
        assertThat(positions).hasSize(1);
        assertThat(positions.getFirst().returned()).isEqualByComparingTo("3");
        assertThat(positions.getFirst().codes()).containsExactly("5900000000001");
    }

    @Test
    void rowsNumberedOneByOneAndBeforeRowWithoutAfter() {
        List<CorrectionPositions.Position> positions = CorrectionPositions.of(List.of(
                line("1", true, "0590000000001", "MASLO", "10", "5"),
                line("2", false, "0590000000001", "MASLO", "0", "5"),
                line("3", true, null, "Ser  żółty", "2", "20")));
        assertThat(positions).extracting(position -> position.returned().intValue()).containsExactly(10, 2);
        assertThat(positions.get(0).codes()).containsExactly("590000000001");
        assertThat(positions.get(1).key()).isEqualTo("name:SER ŻÓŁTY");
        assertThat(positions.get(1).codes()).isEmpty();
    }

    @Test
    void differencesWithoutBeforeRows() {
        List<CorrectionPositions.Position> positions = CorrectionPositions.of(List.of(
                line("1", false, "5900000000001", "MASLO", "-4", "5"),
                line("2", false, "5900000000002", "MLEKO", "12", "-0.5"),
                line("3", false, "5900000000003", "RABAT", null, null)));
        assertThat(positions.get(0).returned()).isEqualByComparingTo("4");
        assertThat(positions.get(1).returned()).isEqualByComparingTo("0");
        assertThat(positions.get(2).returned()).isNull();
    }

    @Test
    void priceChangeSplitIntoTwoRowsReturnsNothing() {
        List<CorrectionPositions.Position> positions = CorrectionPositions.of(List.of(
                line("1", true, "5900000000001", "MASLO", "180", "5"),
                line("1", false, "5900000000001", "MASLO", "88.61", "5"),
                line("2", false, "5900000000001", "MASLO", "91.39", "4")));
        assertThat(positions).hasSize(1);
        assertThat(positions.getFirst().returned()).isEqualByComparingTo("0");
    }

    private static LineCodes line(String number, boolean before, String gtin, String name, String quantity,
            String price) {
        return new LineCodes(number, before, gtin, null, name, Map.of(), null,
                quantity == null ? null : new BigDecimal(quantity), price == null ? null : new BigDecimal(price));
    }
}
