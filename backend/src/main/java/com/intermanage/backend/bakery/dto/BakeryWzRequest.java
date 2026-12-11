package com.intermanage.backend.bakery.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

/**
 * Zapis kafelka: zastępuje jego ilości. Wiersz bez ilości i bez zwrotu (puste albo 0) znika, chyba że artykuł dopisano
 * ręcznie. {@code returnQuantity}: zwrot dopisany długopisem na WZ.
 */
public record BakeryWzRequest(@Size(max = 100, message = "Numer WZ ma najwyżej 100 znaków") String number,
        LocalDate deliveryDate, @NotNull List<@Valid Line> lines) {

    public record Line(@NotNull UUID productId,
            @PositiveOrZero(message = "Ilość nie może być ujemna")
            @Digits(integer = 9, fraction = 3, message = "Ilość ma najwyżej 3 miejsca po przecinku") BigDecimal quantity,
            BigDecimal scannedQuantity,
            @PositiveOrZero(message = "Zwrot nie może być ujemny")
            @Digits(integer = 9, fraction = 3, message = "Zwrot ma najwyżej 3 miejsca po przecinku")
            BigDecimal returnQuantity,
            BigDecimal scannedReturnQuantity, boolean manual) {
    }
}
