package com.intermanage.backend.sales.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Gorsza marża wobec innego sklepu: ten sam okres w obu sklepach, artykuły połączone po ITM8 i po połączeniach
 * artykułów sklepów. Jeden poziom drzewa naraz: pod {@code parent} pozycje nomenklatury ({@link #groups}) albo, pod
 * podrodziną i „Bez nomenklatury”, artykuły ({@link #articles}). Marża % zawsze od sprzedaży brutto, w podstawie
 * {@link #basis}; różnice w punktach procentowych to nasza marża minus ich (na minusie = gorzej).
 */
public record MarginGapReport(LocalDate from, LocalDate to, OtherStore other, Basis basis, Thresholds thresholds,
        String parent, boolean articleLevel, Group total, List<Group> groups, List<Article> articles,
        LocalDate ourLastSaleDate, LocalDate theirLastSaleDate) {

    /** Marża sprzedaży (netto − FIFO) albo po likwidacjach (PL z okresu, wartość zakupu). */
    public enum Basis {
        SALES, AFTER_LOSSES
    }

    /** Powód gorszej marży artykułu. */
    public enum Reason {
        /** Sprzedajemy taniej: nasza cena netto za sztukę niższa. */
        PRICE,
        /** Kupujemy drożej: nasz koszt FIFO za sztukę wyższy. */
        COST,
        /** Większa część naszej sprzedaży poszła w promocji. */
        PROMOTION,
        /** Większe likwidacje (tylko marża po stratach). */
        LOSSES,
        /** Żadne z powyższych (np. inna stawka VAT). */
        OTHER
    }

    public record OtherStore(UUID id, String number, String name) {
    }

    /** Progi, od których artykuł jest „z gorszą marżą”. */
    public record Thresholds(BigDecimal minGapPoints, BigDecimal minQuantity, BigDecimal minSaleValue) {
    }

    /** Sumy jednej strony; {@code marginValue} i {@code marginPercent} w podstawie raportu. */
    public record Side(BigDecimal quantity, BigDecimal costValue, BigDecimal saleValueGross, BigDecimal saleValueNet,
            BigDecimal lossValue, BigDecimal marginValue, BigDecimal marginPercent) {
    }

    /**
     * Rozbicie różnicy marży % grupy (sumuje się do {@code gapPoints}): gorsze marże na tych samych artykułach,
     * inny udział artykułów w sprzedaży, artykuły sprzedane tylko u nas, artykuły sprzedane tylko u nich.
     */
    public record Decomposition(BigDecimal samePoints, BigDecimal mixPoints, BigDecimal oursOnlyPoints,
            BigDecimal theirsOnlyPoints) {
    }

    /** Artykuły grupy z gorszą marżą (po progach i filtrze powodu). */
    public record Worse(int articles, BigDecimal lostMargin, BigDecimal ourSaleValueGross, BigDecimal ourMarginPercent,
            BigDecimal theirMarginPercent, BigDecimal gapPoints, int price, int cost, int promotion, int losses,
            int other) {
    }

    /** Pozycja nomenklatury; kod pusty = bez nomenklatury, {@code total} = cały sklep. */
    /**
     * Pozycja nomenklatury; kod pusty = bez nomenklatury, {@code total} = cały sklep. {@code suspectArticles} = artykuły z
     * kosztem FIFO wyraźnie innym niż ostatni zakup (informacja, wchodzą do sum). Sprzedaż z dni gazetki (gazetka
     * sklepu albo MEA) jest odjęta od sprzedaży okresu w każdym sklepie: marża jest wtedy celowo niska, a zakup
     * wyrównuje baza ceną cesji. {@code leafletArticles} = artykuły, którym odjęto takie dni.
     */
    public record Group(String code, String name, Side ours, Side theirs, BigDecimal gapPoints,
            Decomposition decomposition, int pairedArticles, int suspectArticles, int leafletArticles, Worse worse) {
    }

    /** Ostatnie przyjęcie PZ: cena zakupu netto za sztukę, dzień i dostawca. */
    public record Purchase(BigDecimal price, LocalDate date, String supplierCode, String supplierName) {
    }

    /**
     * Artykuł: {@code key} to wiersz (nasz ITM8 albo ich, gdy sprzedali tylko oni), ceny i koszty netto za sztukę w
     * okresie, efekty w zł (na plus = tracimy): cena (ich cena − nasza) × nasza ilość, zakup (nasz koszt − ich) ×
     * nasza ilość, likwidacje (nasze − ich na sztukę × nasza ilość). {@code lostMargin} = suma efektów w podstawie.
     * Koszt FIFO za sztukę różny od ostatniego zakupu o ponad połowę ({@code *FifoSuspect}) to informacja (gratis albo
     * starsze dostawy w innej cenie); artykuł porównujemy normalnie. {@code *LeafletQuantity} = sztuki z dni gazetki odjęte od sprzedaży.
     * {@code *MarginShare} = marża artykułu w zł jako % sprzedaży brutto całego sklepu (porównuje sklepy różnej
     * wielkości); {@code earnsMore} = marża % niższa, ale ten udział nie niższy niż u nich: taniej, ale zarabiamy
     * więcej, więc artykuł nie jest „z gorszą marżą” i nic nie tracimy.
     */
    public record Article(String key, String itm8, String theirItm8, String name, String ean, String brand,
            UUID linkId, Side ours, Side theirs, boolean paired, BigDecimal gapPoints, boolean worse,
            boolean earnsMore, BigDecimal ourMarginShare, BigDecimal theirMarginShare,
            BigDecimal lostMargin, BigDecimal priceEffect, BigDecimal costEffect, BigDecimal lossEffect,
            BigDecimal ourPrice, BigDecimal theirPrice, BigDecimal priceDiffPercent, BigDecimal ourCost,
            BigDecimal theirCost, BigDecimal costDiffPercent, BigDecimal ourPromoShare, BigDecimal theirPromoShare,
            BigDecimal ourLossPercent, BigDecimal theirLossPercent, Purchase ourPurchase, Purchase theirPurchase,
            BigDecimal purchaseDiffPercent, boolean ourFifoSuspect, boolean theirFifoSuspect,
            BigDecimal ourLeafletQuantity, BigDecimal theirLeafletQuantity, List<Reason> reasons,
            Now now) {
    }

    /** Stan dziś w każdym sklepie. */
    public record Now(Shelf ours, Shelf theirs) {
    }

    /**
     * Cena na półce (z promocją z kasy, gdy trwa) i marża % dziś: z tej ceny i ostatniego zakupu, od brutto (VAT z
     * proporcji sprzedaży okresu).
     */
    public record Shelf(BigDecimal salePrice, BigDecimal promoPrice, LocalDate promoTo, BigDecimal marginPercent) {
    }
}
