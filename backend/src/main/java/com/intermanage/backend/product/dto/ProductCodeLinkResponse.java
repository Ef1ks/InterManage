package com.intermanage.backend.product.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * Kod do dopięcia. {@code status}: WAITING (czeka na makro albo makro go właśnie dopina: {@code inMacro}), FAILED
 * (makro go nie dopięło, powód w {@code failure}), NO_ARTICLE (karta artykułu w Mercalys była pusta: artykuł trzeba
 * założyć, {@code articleQueued} = plik z artykułem już idzie do programu sklepu) albo DONE (kod jest przy artykule
 * w multikodach lub kartotece, dopięło go makro albo oznaczono go jako dopięty ręcznie). {@code confirmed}: potwierdziły
 * to dane sklepu. {@code noDeposit}: towar bez kaucji, kod dostaje pustą kaucję. {@code salePack}: opakowanie kodu,
 * {@code priceFactor}: współczynnik ceny kodu promocyjnego (puste = bez zmiany). {@code newArticle}: artykuł
 * założony po ostatnim raporcie kartoteki, {@code itm8} to na razie jego EAN. {@code removal}: zlecenie usuwa kod z
 * artykułu, więc DONE znaczy, że kodu już przy nim nie ma.
 */
public record ProductCodeLinkResponse(UUID id, String itm8, String name, String ean, Status status,
        boolean confirmed, boolean noDeposit, BigDecimal salePack, BigDecimal priceFactor, boolean inMacro, String failure, boolean articleQueued,
        boolean newArticle, boolean removal,
        String createdBy, Instant createdAt, Instant doneAt) {

    public enum Status {
        WAITING, FAILED, NO_ARTICLE, DONE
    }
}
