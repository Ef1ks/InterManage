package com.intermanage.backend.produceorder.dto;

import java.math.BigDecimal;

import com.intermanage.backend.produceorder.component.StockCheck;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Policzona ilość artykułu (kg na wagę, inaczej sztuki); {@code reason} = z którego powodu był na liście. */
public record ProduceRecountRequest(@NotBlank @Size(max = 20) String itm8,
        @NotNull(message = "Wpisz policzoną ilość") @DecimalMin(value = "0", message = "Ilość nie może być ujemna")
        @DecimalMax(value = "99999.999", message = "Za duża ilość") BigDecimal quantity,
        StockCheck.Reason reason) {
}
