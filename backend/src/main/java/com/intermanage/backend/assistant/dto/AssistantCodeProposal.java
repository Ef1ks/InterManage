package com.intermanage.backend.assistant.dto;

import com.intermanage.backend.product.dto.ProductCodeLinkResponse;

/**
 * Propozycja dopięcia kodu z opakowania do artykułu, pod odpowiedzią z przyciskiem zatwierdzenia. {@code link}:
 * najnowsze zlecenie tego kodu (może być do innego artykułu), dołączane przy odczycie, w zapisie puste.
 */
public record AssistantCodeProposal(String itm8, String name, String brand, String ean,
        ProductCodeLinkResponse link) {

    public AssistantCodeProposal withLink(ProductCodeLinkResponse current) {
        return new AssistantCodeProposal(itm8, name, brand, ean, current);
    }
}
