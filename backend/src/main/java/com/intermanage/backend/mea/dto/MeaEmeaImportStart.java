package com.intermanage.backend.mea.dto;

import jakarta.validation.constraints.Size;

/** Początek wczytania historii z eMEA: nazwa pliku (zwykle mea.db) do wpisu w historii wczytań. */
public record MeaEmeaImportStart(@Size(max = 255) String fileName) {
}
