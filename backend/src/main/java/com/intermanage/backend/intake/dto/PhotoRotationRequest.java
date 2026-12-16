package com.intermanage.backend.intake.dto;

import jakarta.validation.constraints.NotNull;

/** Obrót zdjęcia dostawy: stopnie w prawo od pliku (0, 90, 180, 270), nie od obecnego położenia. */
public record PhotoRotationRequest(@NotNull(message = "Podaj obrót zdjęcia") Integer rotation) {
}
