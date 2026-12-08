package com.intermanage.backend.document.dto;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

/**
 * Dokument do przypięcia: korekta do przyjęcia albo przyjęcie do korekty. {@code commonItems}: ile artykułów (ITM8)
 * korekty jest też w przyjęciu - po tym najłatwiej poznać, której dostawy dotyczy korekta. {@code commonArticles}:
 * te artykuły z ilością i ceną zakupu po obu stronach (kandydat i dokument, z którego się przypina), żeby było widać,
 * czy korekta pasuje do dostawy ilością i ceną, a nie tylko samym artykułem.
 */
public record CorrectionCandidate(
        UUID id,
        String type,
        String typeSingular,
        String number,
        LocalDateTime documentDate,
        String supplierName,
        String supplierDocumentNumber,
        int lineCount,
        BigDecimal purchaseValue,
        int commonItems,
        List<CommonArticle> commonArticles) {

    /**
     * Wspólny artykuł; ilości to sumy linii o tym ITM8 (ze znakiem, korekta zwykle na minus), cena zakupu z pierwszej
     * linii. {@code candidate*}: w dokumencie z listy, {@code document*}: w dokumencie, z którego się przypina.
     */
    public record CommonArticle(
            String itm8,
            String name,
            String unit,
            BigDecimal candidateQuantity,
            BigDecimal candidatePrice,
            BigDecimal documentQuantity,
            BigDecimal documentPrice) {
    }
}
