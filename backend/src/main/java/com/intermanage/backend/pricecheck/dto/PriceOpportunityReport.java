package com.intermanage.backend.pricecheck.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.pricecheck.entity.PriceOpportunityConfidence;
import com.intermanage.backend.product.dto.ArticleLinkSource;

/**
 * Okazje cenowe: artykuły, które sklep sprzedaje dużo i stale bez promocji, a na których można podnieść cenę bez utraty
 * sprzedaży albo kupić taniej. Sprzedaż okresu {@code from}-{@code to} (do ostatniego dnia sprzedaży), zakupy z
 * przyjęć PZ od {@code purchasesFrom} do dziś we wszystkich sklepach użytkownika ({@code stores}, bieżący pierwszy).
 * {@code aiAvailable}: model AI jest skonfigurowany, więc brakujące uzasadnienia da się dopisać.
 */
public record PriceOpportunityReport(
        LocalDate from,
        LocalDate to,
        LocalDate purchasesFrom,
        int strongCount,
        boolean aiAvailable,
        List<Store> stores,
        List<Row> rows) {

    public record Store(UUID id, String number, String name) {
    }

    /**
     * Artykuł z okazją: {@code raise} (podnieść cenę) albo {@code purchase} (kupić taniej), albo obie; odwrotnie
     * {@code lower}: cena odebrała klientów (wtedy bez okazji). {@code monthlyGain}: o ile więcej marży w miesiącu
     * dałyby okazje razem przy tej samej sprzedaży, a przy {@code lower} szacunek zmiany marży po obniżce (bywa ujemny).
     * {@code note}: uzasadnienie AI dla tych faktów, {@code null} = jeszcze go nie ma. {@code link}: do okna łączenia
     * z tym samym towarem pod innym kodem w innym sklepie.
     */
    public record Row(
            String itm8,
            String ean,
            String name,
            String brand,
            String nomenclature,
            Strength strength,
            Raise raise,
            Purchase purchase,
            Lower lower,
            BigDecimal monthlyGain,
            List<Month> months,
            Note note,
            ArticleLinkSource link) {
    }

    /**
     * Dlaczego to mocny artykuł. {@code quantityPerMonth}: sprzedaż na miesiąc w okresie, {@code regularShare}: % sztuk
     * sprzedanych poza dniami promocji i gazetki, {@code rank}: miejsce w sklepie według sztuk poza promocją,
     * {@code steadyMonths}: z ilu ostatnich pełnych miesięcy (do 6) każdy miał sprzedaż, {@code trend}: % zmiany
     * sprzedaży 3 ostatnich pełnych miesięcy wobec 3 wcześniejszych ({@code null} bez danych).
     */
    public record Strength(
            BigDecimal quantityPerMonth,
            BigDecimal saleGrossPerMonth,
            BigDecimal regularShare,
            int rank,
            int steadyMonths,
            BigDecimal trend,
            BigDecimal marginPercent) {
    }

    /** Dowód, że podwyżka nie obniży sprzedaży. */
    public enum Evidence {
        /** Inne sklepy sprzedają ten towar drożej i dalej go sprzedają. */
        MARKET,
        /** Nasza wcześniejsza podwyżka nie obniżyła sprzedaży. */
        HISTORY,
        /** Marża poniżej wymaganej (słabszy dowód, tylko razem z mocną sprzedażą). */
        LOW_MARGIN,
        /** Odwrotnie: po naszej podwyżce sprzedaż spadła, a cena dalej jest po podwyżce. */
        LOST_SALES,
        /** Odwrotnie: inny sklep sprzedaje taniej i względem swojej wielkości wyraźnie więcej. */
        CHEAPER_SELLS_MORE
    }

    /**
     * Podnieść cenę. {@code price}: zwykła cena brutto dziś, {@code suggestedPrice}: proponowana, marże od ostatniego
     * zakupu (albo kosztu FIFO), {@code monthlyGain}: więcej marży w miesiącu przy sprzedaży poza promocją jak
     * w okresie. {@code stores}: inne sklepy z ceną tego towaru, {@code history}: ostatnia podwyżka u nas.
     */
    public record Raise(
            BigDecimal price,
            BigDecimal suggestedPrice,
            BigDecimal marginNow,
            BigDecimal marginAfter,
            BigDecimal requiredMargin,
            BigDecimal monthlyGain,
            List<Evidence> evidence,
            PriceOpportunityConfidence confidence,
            List<StorePrice> stores,
            PriceChange history) {
    }

    /**
     * Cena sprzedaży towaru w innym sklepie (za naszą sztukę), jego sprzedaż na miesiąc w tym samym okresie i popyt
     * względem wielkości sklepu: sztuki na 1000 zł obrotu całego sklepu ({@code null} bez obrotu).
     */
    public record StorePrice(UUID storeId, String storeNumber, String storeName, BigDecimal price,
            BigDecimal quantityPerMonth, BigDecimal demand) {
    }

    /**
     * Cena odstrasza klientów: zwykła cena dziś, proponowana niższa, sprzedaż poza promocją na miesiąc dziś
     * i szacowana po obniżce, marże od ostatniego zakupu, {@code monthlyGain}: zmiana marży zł na miesiąc (ujemna = obniżka
     * się nie zwróci), {@code ourDemand}: nasze sztuki na 1000 zł obrotu sklepu.
     */
    public record Lower(
            BigDecimal price,
            BigDecimal suggestedPrice,
            BigDecimal quantityNow,
            BigDecimal quantityExpected,
            BigDecimal marginNow,
            BigDecimal marginAfter,
            BigDecimal monthlyGain,
            BigDecimal ourDemand,
            List<Evidence> evidence,
            PriceOpportunityConfidence confidence,
            List<StorePrice> stores,
            PriceChange history) {
    }

    /**
     * Podwyżka w miesiącu {@code month}: typowa cena przed i po oraz średnia sprzedaż miesięczna do 3 miesięcy przed
     * i po. {@code held}: sprzedaż nie spadła (najwyżej o 8%).
     */
    public record PriceChange(LocalDate month, BigDecimal priceBefore, BigDecimal priceAfter,
            BigDecimal quantityBefore, BigDecimal quantityAfter, boolean held) {
    }

    /**
     * Kupić taniej: nasza ostatnia zwykła dostawa ({@code ours}) i najtańsza aktualna oferta ({@code offer}): ostatnia
     * dostawa od tego dostawcy w innym sklepie albo u nas od innego dostawcy, nie starsza niż 45 dni przed naszym
     * zakupem (dawna cena to zwykle inflacja, nie okazja). {@code sameSupplier}: ten sam dostawca co nasz, czyli do
     * negocjacji. {@code oneOff}: taniej było tylko jednorazowo (osobna kategoria). {@code monthlyGain}: oszczędność
     * w miesiącu przy sprzedaży z okresu. {@code deliveries}: ostatnie dostawy wszystkich sklepów, od najnowszej.
     */
    public record Purchase(
            PurchaseDelivery ours,
            PurchaseDelivery offer,
            boolean sameSupplier,
            BigDecimal monthlyGain,
            PriceOpportunityConfidence confidence,
            boolean oneOff,
            List<PurchaseDelivery> deliveries) {
    }

    /** Dlaczego dostawa była jednorazowa: cena nietypowa, dużo taniej niż zwykle w sklepie, nietypowo duża partia. */
    public enum OneOff {
        OUTLIER, PRICE, QUANTITY
    }

    /**
     * Przyjęcie PZ sklepu: ilość i opakowanie jak na bonie, {@code price} = cena netto za naszą sztukę,
     * {@code invoiceId}: faktura KSeF przyjęcia ({@code null} bez niej), {@code oneOff}: jednorazowa ({@code null} =
     * zwykła dostawa).
     */
    public record PurchaseDelivery(
            UUID storeId,
            String storeNumber,
            String storeName,
            boolean ourStore,
            UUID documentId,
            String number,
            LocalDate date,
            String supplierCode,
            String supplierName,
            BigDecimal quantity,
            BigDecimal packFactor,
            BigDecimal price,
            UUID invoiceId,
            String invoiceNumber,
            OneOff oneOff) {
    }

    /** Pełny miesiąc sprzedaży: ilość i typowa cena brutto (75. percentyl cen dnia). */
    public record Month(LocalDate month, BigDecimal quantity, BigDecimal price) {
    }

    /** Uzasadnienie AI: dlaczego, ostrzeżenie (może być puste) i ocena pewności modelu. */
    public record Note(String why, String caution, PriceOpportunityConfidence confidence) {
    }

    /** Uzasadnienie artykułu w odpowiedzi na prośbę o brakujące. */
    public record NoteItem(String itm8, Note note) {
    }
}
