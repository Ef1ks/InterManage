package com.intermanage.backend.auth.dto;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.intermanage.backend.auth.entity.PermissionCategory;
import com.intermanage.backend.auth.entity.PermissionLevel;
import com.intermanage.backend.layout.dto.PageLayoutsResponse;
import com.intermanage.backend.store.dto.StoreSummary;

public record MeResponse(
        UUID id,
        String username,
        String displayName,
        String email,
        String roleName,
        boolean owner,
        Map<PermissionCategory, PermissionLevel> permissions,
        /** Frontend wpuszcza tylko na ekran ustawienia hasła, backend blokuje resztę API. */
        boolean passwordChangeRequired,
        /** Sklepy do wyboru w przełączniku: właściciel wszystkie aktywne, pracownik przypisane aktywne. */
        List<StoreSummary> stores,
        /** Wygląd sklepów: menu, kafelki i nazwy ustawione przez właściciela. */
        PageLayoutsResponse pageLayouts,
        /** Zawsze puste: dawna kolejność menu, czytają ją tylko karty przeglądarki otwarte przed wdrożeniem. */
        Map<UUID, List<String>> sidebarOrders,
        /** Własne zdjęcie w tle aplikacji tego konta, {@code null} = bez zdjęcia. */
        BackgroundResponse background,
        /** Zdjęcie profilowe tego konta, {@code null} = inicjały. */
        AvatarResponse avatar,
        /**
         * Po tylu minutach bez ruchu myszy i klawiatury przeglądarka blokuje konto ({@code POST /api/auth/lock}),
         * {@code null} = konto bez blokady (właściciel konta wyłączył automatyczne wylogowywanie albo PIN).
         */
        Integer idleLockMinutes,
        /** Konto zleca zadania (właściciel albo włączone przez niego zlecanie). */
        boolean canAssignTasks,
        /** Uprawnienia w każdym sklepie z {@code stores}: ranga konta w tym sklepie. */
        Map<UUID, Map<PermissionCategory, PermissionLevel>> storePermissions,
        /** Nazwa rangi konta w sklepie (sklep bez rangi pominięty). */
        Map<UUID, String> storeRoles,
        /** Sklepy, w których konto jest Aderonem (właściciel wszystkie). */
        List<UUID> adminStores,
        /** Sklepy, w których konto zleca zadania. */
        List<UUID> taskAssignStores,
        /** Sklepy z włączoną mapą sklepu i datami ważności (włącza właściciel). */
        List<UUID> shelfMapStores,
        /** Sklepy, w których konto widzi liderów działów i Aktualnie w pracy (zastępca kierownika i wyżej). */
        List<UUID> teamStores,
        /** Pasek i licznik nowych wersji programów z „Do pobrania” (Moje konto, domyślnie wyłączone). */
        boolean downloadNotifications) {
}
