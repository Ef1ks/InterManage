package com.intermanage.backend.produceorder.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.produceorder.component.StockCheck;

/**
 * Lista „Do przeliczenia”: artykuły warzyw, których stan w kartotece wygląda na błędny, od największej kwoty, i
 * przeliczenia z ostatnich dni.
 *
 * @param stockDate       z kiedy jest stan (ostatni import kartoteki)
 * @param salesDate       ostatni dzień sprzedaży
 * @param deliveriesKnown czy przyjęcia są wgrane na bieżąco (bez nich nie porównujemy stanu z dostawami)
 * @param pauseDays       przez tyle dni przeliczony artykuł nie wraca na listę
 * @param waiting         inwentaryzacja, w której zbierają się przeliczenia i czeka na wgranie; {@code null} = nie ma
 */
public record ProduceRecountList(LocalDateTime stockDate, LocalDate salesDate, boolean deliveriesKnown, int pauseDays,
        Waiting waiting, List<Item> items, List<Counted> counted) {

    /** @param lineCount artykułów w inwentaryzacji */
    public record Waiting(UUID id, Instant createdAt, long lineCount) {
    }

    /**
     * @param weighed  na wagę: ilości w kg, inaczej w sztukach
     * @param suspect  ile stanu jest najpewniej błędne
     * @param value    to w cenie zakupu; {@code null} = nieznana cena
     * @param received przyjęte w ostatnich {@code shelfDays} dniach; {@code null} = dostaw nie znamy
     */
    public record Item(String itm8, String ean, String name, String brand, String kind, boolean weighed,
            BigDecimal stock, StockCheck.Reason reason, BigDecimal suspect, BigDecimal value, BigDecimal average,
            int idleDays, LocalDate lastSale, BigDecimal received, int shelfDays) {
    }

    /**
     * @param difference policzone minus stan w kartotece, w cenie zakupu; {@code null} = nieznana cena
     * @param loaded     inwentaryzacja z tym przeliczeniem jest już wgrana do Mercalys
     */
    public record Counted(UUID id, String itm8, String name, boolean weighed, StockCheck.Reason reason,
            BigDecimal stockBefore, BigDecimal quantity, BigDecimal difference, Instant countedAt, String countedBy,
            boolean loaded) {
    }
}
