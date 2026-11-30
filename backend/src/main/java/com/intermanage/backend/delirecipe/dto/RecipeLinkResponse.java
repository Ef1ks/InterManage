package com.intermanage.backend.delirecipe.dto;

import java.util.UUID;

/** Nowe przypięcie i to, które zastąpiło ("Cofnij" przywraca {@code previousLinkId}). */
public record RecipeLinkResponse(RecipeArticle article, UUID previousLinkId) {
}
