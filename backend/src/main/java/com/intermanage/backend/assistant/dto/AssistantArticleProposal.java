package com.intermanage.backend.assistant.dto;

import java.util.UUID;

import com.intermanage.backend.newarticle.dto.NewArticleResponse;

/**
 * Propozycja założenia kartoteki towaru, którego sklep nie ma, pod odpowiedzią z przyciskiem otwierającym formularz.
 * {@code ean} pusty przy towarze na wagę. {@code order}: zlecenie tej kartoteki, dołączane przy odczycie, w zapisie
 * puste.
 */
public record AssistantArticleProposal(UUID id, String ean, String name, String brand, String size, boolean weighed,
        boolean deposit, NewArticleResponse order) {

    public AssistantArticleProposal withOrder(NewArticleResponse current) {
        return new AssistantArticleProposal(id, ean, name, brand, size, weighed, deposit, current);
    }
}
