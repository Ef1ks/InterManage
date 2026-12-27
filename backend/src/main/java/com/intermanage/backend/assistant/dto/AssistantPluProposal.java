package com.intermanage.backend.assistant.dto;

import java.util.Set;
import java.util.UUID;

import com.intermanage.backend.plucard.dto.PluCodeResponse;
import com.intermanage.backend.plucard.entity.PluCardField;

/**
 * Propozycja założenia kodu PLU artykułowi, pod odpowiedzią z pytaniem „Założyć kod PLU?”. {@code scaleEan}: kod 24,
 * który artykuł już ma; pusty = dostanie pierwszy wolny kod 24. {@code composition}, {@code producer}, {@code storage}:
 * teksty Karty PLU z odczytu zdjęcia etykiety albo podane przez osobę (już oczyszczone, puste = bez zmian),
 * {@code shelfLifeDays}: termin spożycia z rodzaju towaru albo podany przez osobę. {@code request}: najnowsze zlecenie
 * z tej propozycji, dołączane przy odczycie, w zapisie puste. {@code replacedPlu}: numer PLU, który zostanie usunięty
 * i założony od nowa (puste = zwykłe założenie), {@code section}: sekcja wagi. {@code editedPlu}: numer PLU, którego
 * Kartę PLU zmieniają same teksty, bez nowego kodu (pytanie „Zmienić Kartę PLU?”; puste w starszych propozycjach).
 * {@code clear}: pola Karty PLU do wyczyszczenia, {@code removedPlu}: numer PLU, który zostanie tylko usunięty.
 */
public record AssistantPluProposal(UUID id, String itm8, String name, String brand, String scaleEan,
        String composition, String producer, String storage, Integer shelfLifeDays, PluCodeResponse request,
        String replacedPlu, String section, String editedPlu, Set<PluCardField> clear, String removedPlu) {

    public AssistantPluProposal {
        clear = clear == null ? Set.of() : clear;
    }

    public AssistantPluProposal withRequest(PluCodeResponse current) {
        return new AssistantPluProposal(id, itm8, name, brand, scaleEan, composition, producer, storage, shelfLifeDays,
                current, replacedPlu, section, editedPlu, clear, removedPlu);
    }
}
