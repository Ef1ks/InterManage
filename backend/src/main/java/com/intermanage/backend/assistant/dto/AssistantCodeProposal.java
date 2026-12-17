package com.intermanage.backend.assistant.dto;

import com.intermanage.backend.product.dto.ProductCodeLinkResponse;

/**
 * Propozycja dopięcia kodu z opakowania do artykułu, pod odpowiedzią z pytaniem „Dopiąć?”. {@code noDeposit}: osoba
 * napisała, że towar jest bez kaucji (puste w starszych rozmowach). {@code link}: najnowsze zlecenie tego kodu (może być
 * do innego artykułu), dołączane przy odczycie, w zapisie puste.
 */
public record AssistantCodeProposal(String itm8, String name, String brand, String ean, Boolean noDeposit,
        ProductCodeLinkResponse link) {

    public AssistantCodeProposal withLink(ProductCodeLinkResponse current) {
        return new AssistantCodeProposal(itm8, name, brand, ean, noDeposit, current);
    }
}
