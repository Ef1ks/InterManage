package com.intermanage.backend.produceorder.dto;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;

import com.intermanage.backend.produceorder.component.ProduceDemand;
import com.intermanage.backend.produceorder.entity.ProduceCategory;

/**
 * Propozycja zamówienia warzyw i owoców: ile każdego rodzaju potrzeba od dnia dostawy do następnej dostawy.
 *
 * @param calendarReady  czy kalendarz sezonowości ma rodzaje (bez niego nie ma propozycji)
 * @param newNames       nazwy artykułów tego sklepu jeszcze bez rodzaju (nie ma ich w propozycji)
 * @param lastSaleDate   ostatni dzień sprzedaży, z której liczono
 * @param useStock       ustawienie sklepu: odejmować stan
 * @param stockUsed      czy stan odjęto (przy dacie z przeszłości nie, bo nie znamy stanu z tamtego dnia)
 * @param stockDate      data raportu ze stanami
 * @param coverDays      dni otwarcia, na które ma starczyć zamówienie
 * @param lossDays       z ilu dni są straty (najwyżej od pierwszego protokołu likwidacji), 0 = nie ma protokołów
 * @param departmentLoss straty stoiska z tych dni (zakup netto)
 * @param departmentLossPercent straty wobec zakupu towaru sprzedanego i wyrzuconego
 */
public record ProduceOrderProposal(boolean calendarReady, int newNames, LocalDate orderDate, LocalDate deliveryDate,
        LocalDate nextDeliveryDate, LocalDate lastSaleDate, boolean useStock, boolean stockUsed,
        LocalDateTime stockDate, List<LocalDate> coverDays, int lossDays, BigDecimal departmentLoss,
        BigDecimal departmentLossPercent, List<Item> items, List<MissingKind> missing) {

    public enum Flag {
        /** W dniach zamówienia trwa promocja. */
        PROMOTION,
        /** Popyt rośnie w następnych tygodniach według kalendarza. */
        SEASON_STARTS,
        SEASON_ENDS,
        /** Straty powyżej progu: zamówienie (a ze stanami zapas) jest pomniejszone. */
        HIGH_LOSS,
        /** Od co najmniej 3 dni otwarcia bez sprzedaży: pewnie zabrakło. */
        OUT_OF_STOCK,
        /** Sprzedaje się tak rzadko, że zamawia się tylko po sprawdzeniu półki. */
        RARE,
        /** Stan w kartotece poniżej zera. */
        NEGATIVE_STOCK,
        /** Bez sprzedaży rok temu: sezon tylko z kalendarza. */
        NO_HISTORY
    }

    /**
     * @param kilograms    ilości w kg (opakowania o znanej wadze przeliczone), inaczej w sztukach
     * @param quantity     ile zamówić
     * @param forecast     przewidywana sprzedaż od dostawy do następnej dostawy
     * @param days         prognoza na kolejne {@code coverDays}
     * @param ownUse       ile w tyle dni bierze zwykle kuchnia i sklep na własne potrzeby; nie wchodzi do {@code quantity}, bo
     *                     kuchnia składa osobne zamówienie
     * @param dailyNow     średnia dzienna sprzedaż teraz; {@code null}, gdy rodzaju teraz nie sprzedajemy
     * @param seasonFactor ile razy sezon i święta zmieniają sprzedaż wobec obecnej
     * @param promoFactor  mnożnik promocji, 1 = bez promocji
     * @param lossPercent  straty wobec sprzedaży, wydań i strat, w ilości
     * @param lossFactor   mnożnik ze strat (przy zamawianiu ze stanami 1)
     * @param buffer       zapas doliczony przy zamawianiu ze stanami
     * @param stock        stan teraz, {@code stockAtDelivery} ile z niego doczeka dostawy
     * @param value        wartość zakupu netto zamówienia
     * @param sold         ile naprawdę się sprzedało, gdy te dni już minęły (sprawdzenie prognozy)
     * @param used         ile naprawdę wydano wewnętrznie w tych dniach
     * @param promotions   zapowiedzi gazetki rodzaju w dniach zamówienia
     */
    public record Item(UUID kindId, String name, ProduceCategory category, boolean kilograms,
            ProduceDemand.Basis basis, BigDecimal quantity, BigDecimal forecast, BigDecimal ownUse,
            List<BigDecimal> days, BigDecimal dailyNow, BigDecimal seasonFactor, BigDecimal promoFactor, BigDecimal lossPercent,
            BigDecimal lossQuantity, BigDecimal lossValue, BigDecimal lossFactor, BigDecimal buffer, BigDecimal stock,
            BigDecimal stockAtDelivery, BigDecimal value, BigDecimal sold, BigDecimal used, Integer shelfLifeDays, String note,
            int sellingStores, List<Flag> flags, List<Article> articles, List<Promotion> promotions) {
    }

    /**
     * Zapowiedź gazetki z formularza IMC, której dni nachodzą na zamówienie. {@code deliveries} to dni dostaw towaru
     * zamawianego tym formularzem.
     */
    public record Promotion(String name, LocalDate dateFrom, LocalDate dateTo, BigDecimal salePrice,
            BigDecimal cardPrice, LocalDateTime orderUntil, List<LocalDate> deliveries) {
    }

    /**
     * Artykuł rodzaju: {@code quantity} to jego część zamówienia według sprzedaży z 14 dni (nowy towar jak przeciętny,
     * towar w promocji razy jej mnożnik), w jednostce sprzedaży artykułu (sztuki opakowań albo kg). {@code fresh}: na
     * stanie, a jeszcze się nie sprzedawał (pierwsza dostawa).
     */
    public record Article(String itm8, String name, String brand, boolean weighed, BigDecimal packKilograms,
            BigDecimal quantity, BigDecimal share, LocalDate lastSale, BigDecimal stock, BigDecimal lossQuantity,
            BigDecimal lossPercent, boolean promotion, boolean fresh) {
    }

    /** Podstawowy rodzaj w sezonie, którego nie sprzedaje żaden sklep, więc nie ma z czego policzyć ilości. */
    public record MissingKind(UUID kindId, String name, ProduceCategory category, String note) {
    }
}
