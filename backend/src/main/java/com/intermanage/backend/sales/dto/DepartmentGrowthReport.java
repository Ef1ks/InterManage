package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.product.dto.ArticleLinkSource;
import com.intermanage.backend.sales.entity.GrowthConfidence;

/**
 * Działy (rejony nomenklatury) na tle wzrostu całego sklepu. Kwoty to sprzedaż brutto, wzrosty w %, różnice
 * w punktach procentowych.
 *
 * @param threshold o ile p.p. dział musi odstawać od sklepu, żeby szukać przyczyny
 * @param problem   dlaczego nie da się porównać (sprzedaż nie obejmuje okresów); wtedy bez działów
 * @param calendar  święta i niedziele handlowe, które wypadły inaczej w obu okresach
 * @param stores    bieżący sklep pierwszy, potem sklepy porównania
 */
public record DepartmentGrowthReport(LocalDate previousFrom, LocalDate previousTo, LocalDate currentFrom,
        LocalDate currentTo, BigDecimal threshold, boolean aiAvailable, String problem, List<String> calendar,
        List<StoreGrowth> stores, List<Department> departments) {

    /** Cały sklep; {@code complete}: sprzedaż sklepu obejmuje oba okresy, inaczej nie bierze udziału w porównaniu. */
    public record StoreGrowth(UUID id, String number, String name, BigDecimal previous, BigDecimal current,
            BigDecimal growth, boolean complete) {
    }

    /** TOO_SMALL: dział odstaje, ale sprzedaje za mało, żeby % coś znaczył. */
    public enum Status {
        ABOVE, BELOW, WITHIN, TOO_SMALL
    }

    /**
     * Skąd wzięła się różnica: artykuły niesprzedawane rok temu, artykuły, które zniknęły, sprzedaż w dniach promocji,
     * przerwy w sprzedaży (towaru brakowało), zmiana ceny i reszta, czyli popyt.
     */
    public enum CauseKind {
        NEW_ARTICLES, LOST_ARTICLES, PROMOTION, STOCK_GAPS, PRICE, DEMAND
    }

    /** Część nadwyżki albo straty działu w zł; suma przyczyn to {@link Department#excess}. */
    public record Cause(CauseKind kind, BigDecimal value) {
    }

    /**
     * @param difference wzrost działu minus wzrost sklepu, p.p.
     * @param excess     o ile zł dział sprzedał więcej (mniej), niż gdyby rósł jak cały sklep
     * @param causes     pozostałe listy też tylko przy dziale ABOVE i BELOW
     * @param candidates artykuły działu, które sprzedają inne sklepy, a my nie (przy BELOW)
     */
    public record Department(String code, String name, Status status, BigDecimal previous, BigDecimal current,
            BigDecimal growth, BigDecimal difference, BigDecimal excess, BigDecimal previousMargin,
            BigDecimal currentMargin, List<Cause> causes, List<Family> families, List<Article> articles,
            List<StoreDepartment> stores, List<Candidate> candidates, Note note) {
    }

    public record Family(String code, String name, BigDecimal previous, BigDecimal current, BigDecimal growth,
            BigDecimal excess) {
    }

    /**
     * Artykuł, który najmocniej ciągnie dział w stronę różnicy. Udział promocji to % sprzedaży okresu z dni promocji.
     * {@code previousGap}, {@code currentGap}: najdłuższa przerwa w sprzedaży (dni), gdy artykuł schodzi regularnie.
     */
    public record Article(String itm8, String ean, String name, String brand, BigDecimal previous, BigDecimal current,
            BigDecimal growth, BigDecimal excess, BigDecimal previousQuantity, BigDecimal currentQuantity,
            BigDecimal previousPrice, BigDecimal currentPrice, BigDecimal previousPromotion,
            BigDecimal currentPromotion, Integer previousGap, Integer currentGap, CauseKind cause,
            List<ArticleStore> stores, ArticleLinkSource link) {
    }

    /** UNKNOWN: kod lokalny bez pary, nie wiadomo, czy sklep ma ten towar pod innym kodem. */
    public enum Presence {
        SOLD, NOT_SOLD, UNKNOWN
    }

    public record ArticleStore(UUID storeId, Presence presence, BigDecimal previous, BigDecimal current,
            BigDecimal growth, BigDecimal currentPromotion) {
    }

    /** SAME: dział odstaje tam w tę samą stronę; OPPOSITE: w przeciwną; NORMAL: rośnie jak cały tamten sklep. */
    public enum Verdict {
        SAME, OPPOSITE, NORMAL, NO_DATA
    }

    public record StoreDepartment(UUID storeId, Verdict verdict, BigDecimal previous, BigDecimal current,
            BigDecimal growth, BigDecimal difference) {
    }

    /** {@code storeId}: sklep, który sprzedał najwięcej. */
    public record Candidate(UUID storeId, String itm8, String ean, String name, String brand, BigDecimal current,
            BigDecimal quantity, int storeCount) {
    }

    public record Note(String why, String otherStores, List<String> actions, String caution,
            GrowthConfidence confidence) {
    }

    public record NoteItem(String code, Note note) {
    }
}
