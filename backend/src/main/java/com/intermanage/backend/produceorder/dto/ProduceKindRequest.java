package com.intermanage.backend.produceorder.dto;

import java.util.List;

import com.intermanage.backend.produceorder.entity.ProduceCategory;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record ProduceKindRequest(
        @NotBlank(message = "Podaj nazwę") @Size(max = 80, message = "Najwyżej 80 znaków") String name,
        @NotNull(message = "Wybierz dział") ProduceCategory category,
        boolean core,
        @NotNull @Size(min = 12, max = 12, message = "Popyt musi mieć 12 miesięcy")
        List<@NotNull @Min(value = 0, message = "Popyt od 0 do 100") @Max(value = 100, message = "Popyt od 0 do 100") Integer> monthDemand,
        @NotNull @Pattern(regexp = "[PI-]{12}", message = "Pochodzenie musi mieć 12 miesięcy") String monthOrigins,
        @NotNull(message = "Podaj trwałość") @Min(value = 1, message = "Co najmniej 1 dzień")
        @Max(value = 180, message = "Najwyżej 180 dni") Integer shelfLifeDays,
        @Size(max = 300, message = "Najwyżej 300 znaków") String note) {
}
