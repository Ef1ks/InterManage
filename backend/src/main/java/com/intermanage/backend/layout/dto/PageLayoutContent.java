package com.intermanage.backend.layout.dto;

import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Wygląd aplikacji: kategorie menu z sekcjami kafelków i własne nazwy modułów. Zapisane jest tylko to, co odbiega od
 * domyślnego układu (ten zna front), więc moduł dodany w nowej wersji trafia na swoje miejsce także w zmienionym sklepie.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record PageLayoutContent(
        @NotNull @Size(max = 60, message = "Za dużo kategorii") List<@NotNull @Valid Group> groups,
        /** Klucz modułu → własna nazwa, opis, ikona i ukrycie. */
        @NotNull @Size(max = 300, message = "Za dużo modułów")
        Map<@Pattern(regexp = KEY, message = "Nieznany moduł") String, @NotNull @Valid Module> items) {

    static final String KEY = "[A-Za-z0-9:_-]{1,60}";

    /** {@code sections} puste ({@code null}) = domyślne moduły kategorii. */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Group(
            @NotNull @Pattern(regexp = KEY, message = "Nieznana kategoria") String key,
            @Size(max = 60, message = "Nazwa może mieć najwyżej 60 znaków") String label,
            @Size(max = 300, message = "Opis może mieć najwyżej 300 znaków") String description,
            @Pattern(regexp = KEY, message = "Nieznana ikona") String icon,
            Boolean hidden,
            /** Kategoria dodana przez właściciela. */
            Boolean custom,
            @Size(max = 40, message = "Za dużo sekcji") List<@NotNull @Valid Section> sections) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Section(
            @Size(max = 60, message = "Nazwa sekcji może mieć najwyżej 60 znaków") String title,
            @NotNull @Size(max = 300, message = "Za dużo modułów")
            List<@NotNull @Pattern(regexp = KEY, message = "Nieznany moduł") String> items) {
    }

    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Module(
            @Size(max = 60, message = "Nazwa może mieć najwyżej 60 znaków") String label,
            @Size(max = 300, message = "Opis może mieć najwyżej 300 znaków") String description,
            @Pattern(regexp = KEY, message = "Nieznana ikona") String icon,
            Boolean hidden) {
    }
}
