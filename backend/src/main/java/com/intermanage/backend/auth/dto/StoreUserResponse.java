package com.intermanage.backend.auth.dto;

import java.time.Instant;
import java.util.UUID;

/**
 * Konto z dostępem do sklepu (Użytkownicy sklepu). {@code rankName}: ranga w tym sklepie („Właściciel” dla
 * właściciela aplikacji). {@code employeeId} i {@code positionName}: stanowisko w Pracownikach tego sklepu; puste
 * u kont spoza sklepu (np. Aderon kilku sklepów, kadry z biura), a {@code positionStoreNumber} podaje sklep, w którym
 * konto pracuje, gdy to inny sklep. {@code manageable}: oglądający stoi wyżej w hierarchii sklepu, więc może
 * zmienić tej osobie stanowisko (a nim rangę) albo przypisać je.
 */
public record StoreUserResponse(
        UUID id,
        String displayName,
        String username,
        String email,
        boolean owner,
        boolean enabled,
        boolean pendingActivation,
        String rankName,
        UUID employeeId,
        String positionName,
        String positionStoreNumber,
        Instant createdAt,
        boolean manageable) {
}
