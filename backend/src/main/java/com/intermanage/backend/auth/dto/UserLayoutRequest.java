package com.intermanage.backend.auth.dto;

import jakarta.validation.constraints.Size;

/** Nowy układ ekranu: JSON (najwyżej 50 tys. znaków) albo {@code null}, czyli powrót do domyślnego. */
public record UserLayoutRequest(@Size(max = 50_000, message = "Układ jest za duży") String data) {
}
