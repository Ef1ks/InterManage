package com.intermanage.backend.assistant.dto;

import java.math.BigDecimal;

import com.intermanage.backend.product.dto.ProductCodeLinkResponse;

/**
 * Propozycja dopięcia kodu z opakowania do artykułu, pod odpowiedzią z pytaniem „Dopiąć?”. {@code noDeposit}: osoba
 * napisała, że towar jest bez kaucji (puste w starszych rozmowach). {@code salePack}: opakowanie kodu, {@code
 * priceFactor}: współczynnik ceny kodu promocyjnego (30… = 0,7), {@code manual}: artykuł wskazała osoba (kierownik),
 * a nie znalazł go asystent; puste w starszych rozmowach. {@code movedFrom}:
 * artykuł, z którego kod się przenosi. {@code newArticle}: artykuł założony po ostatnim raporcie kartoteki ({@code
 * itm8} to na razie jego EAN). {@code removal}: kod ma zniknąć
 * z artykułu, a {@code newPriority} to kod, który przejmie po nim priorytet. {@code link}: najnowsze zlecenie tego kodu (może być do innego
 * artykułu), dołączane przy odczycie, w zapisie puste.
 */
public record AssistantCodeProposal(String itm8, String name, String brand, String ean, Boolean noDeposit,
        BigDecimal salePack, BigDecimal priceFactor, Boolean manual, String movedFrom,
        Boolean newArticle, Boolean removal, String newPriority,
        ProductCodeLinkResponse link) {

    public AssistantCodeProposal(String itm8, String name, String brand, String ean, Boolean noDeposit,
            BigDecimal salePack, BigDecimal priceFactor, Boolean manual, String movedFrom, Boolean newArticle,
            ProductCodeLinkResponse link) {
        this(itm8, name, brand, ean, noDeposit, salePack, priceFactor, manual, movedFrom, newArticle, null, null, link);
    }

    /** Usunięcie kodu z artykułu, a nie dopięcie. */
    public boolean removes() {
        return Boolean.TRUE.equals(removal);
    }

    public AssistantCodeProposal withLink(ProductCodeLinkResponse current) {
        return new AssistantCodeProposal(itm8, name, brand, ean, noDeposit, salePack, priceFactor, manual,
                movedFrom, newArticle, removal, newPriority, current);
    }
}
