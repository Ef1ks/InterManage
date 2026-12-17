package com.intermanage.backend.product.dto;

import java.util.UUID;

/**
 * Artykuł wiersza raportu kilku sklepów do okna łączenia: {@code itm8} w sklepie {@code storeId}. {@code linked}: jest
 * już połączony ręcznie z artykułem innego sklepu, {@code missing}: któryś sklep raportu nie ma w wierszu swojego
 * artykułu, więc można go połączyć.
 */
public record ArticleLinkSource(UUID storeId, String itm8, boolean linked, boolean missing) {
}
