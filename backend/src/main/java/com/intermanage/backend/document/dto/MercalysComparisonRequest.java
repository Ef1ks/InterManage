package com.intermanage.backend.document.dto;

import java.util.List;
import java.util.UUID;

import com.intermanage.backend.common.component.ChunkedUploads;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

/** Wysłane wcześniej w kawałkach raporty Wejścia/Wyjścia (jednego albo kilku sklepów) do porównania z dokumentami. */
public record MercalysComparisonRequest(
        @NotEmpty(message = "Wybierz raporty z Mercalys")
        @Size(max = ChunkedUploads.MAX_PER_OWNER, message = "Najwyżej 20 plików naraz")
        List<@NotNull UUID> uploadIds) {
}
