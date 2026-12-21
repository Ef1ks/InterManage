package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.dataentry.component.ArticleName;
import com.intermanage.backend.dataentry.component.Measure;
import com.intermanage.backend.dataentry.dto.CatalogListItem;
import com.intermanage.backend.dataentry.service.DataEntryLinkService;
import com.intermanage.backend.intake.component.DepositCheck;
import com.intermanage.backend.intake.component.DepositMacro;
import com.intermanage.backend.intake.component.PackCount;
import com.intermanage.backend.intake.component.WeighedGoods;
import com.intermanage.backend.intake.component.WeightInvoiced;
import com.intermanage.backend.intake.service.DeliveryEntryService;

/**
 * Automaty przyjęcia dostaw bez bazy: liczba sztuk z nazwy pozycji, skracanie nazwy nowego artykułu, kaucja z faktury
 * kontra karty artykułów i makro kaucji.
 */
class DeliveryEntryAutomationTests {

    private static final List<DepositCheck.Kind> KINDS = List.of(
            new DepositCheck.Kind((short) 70, "KAUCJA PUSZKA METALOWA", new BigDecimal("0.50")),
            new DepositCheck.Kind((short) 80, "KAUCJA BUTELKA PET", new BigDecimal("0.50")),
            new DepositCheck.Kind((short) 92, "KAUCJA BUTELKA SZKLANA", new BigDecimal("1.00")));

    @Test
    void markdownWordsDoNotTakePartInArticleSearch() {
        // 2026-12-21, Szeszycki: napoje z krótkim terminem, wszystkie przypisane ręcznie.
        String name = "ZPrzecena Hortex Napój 0.5L Jabłko/Marakuja PET KAUCJA Przecena Termin 31.12.2026";
        assertThat(DataEntryLinkService.searchText(name)).isEqualTo("HORTEX NAPOJ 0 5L JABLKO MARAKUJA PET KAUCJA");
        assertThat(DataEntryLinkService.markdown(name)).isTrue();
        assertThat(DataEntryLinkService.markdown("Spomlek Kefir Suszona Śliwka 250G")).isFalse();
        assertThat(DataEntryLinkService.searchText("Ser Gouda Termin Przydatności")).isEqualTo("SER GOUDA TERMIN PRZYDATNOSCI");
    }

    @Test
    void packCountComesFromInvoiceNameWhenItIsUnambiguous() {
        assertThat(PackCount.fromName("BATON PRINCE POLO 35G 32SZT")).isEqualTo(32);
        assertThat(PackCount.fromName("WODA ZYWIEC 1,5L X6")).isEqualTo(6);
        assertThat(PackCount.fromName("JOGURT 12X150G")).isEqualTo(12);
        assertThat(PackCount.fromName("CHRUPKI A'24 80G")).isEqualTo(24);
        assertThat(PackCount.fromName("MLEKO 3,2% /12/")).isEqualTo(12);
        assertThat(PackCount.fromName("MLEKO UHT 1L")).isNull();
        assertThat(PackCount.fromName("SOK 6X1L 12SZT")).isNull();
        assertThat(PackCount.fromName("PAPIER X1")).isNull();
    }

    @Test
    void cartonInInvoiceNameWinsOverStaleCatalogPurchasePrice() {
        // Faktura (S)FS-325544/26/01SP: karton papierosów /10/, w kartotece cena paczki sprzed podwyżki albo cena kartonu.
        DeliveryEntryService.Pack stale = DeliveryEntryService.knownPack(new BigDecimal("185.24"),
                new BigDecimal("14.81"), "P.L&M First Cut Blue 100 /10/ (23.99) TTT PM B26");
        assertThat(stale.size()).isEqualTo(10);
        assertThat(stale.flag()).contains("podaje 10").contains("wskazuje 13");
        DeliveryEntryService.Pack cartonPrice = DeliveryEntryService.knownPack(new BigDecimal("204.60"),
                new BigDecimal("204.60"), "P.Ld Blue Super Line /10/ (26.50) TTT JTI B26");
        assertThat(cartonPrice.size()).isEqualTo(10);
        assertThat(cartonPrice.flag()).isNotNull();
        DeliveryEntryService.Pack same = DeliveryEntryService.knownPack(new BigDecimal("180.97"),
                new BigDecimal("18.10"), "P.L&M Blue Loft Ks Slim /10/ (23.50) TTT PM B26");
        assertThat(same.size()).isEqualTo(10);
        assertThat(same.flag()).isNull();
        // Wielopak w nazwie zostaje za kartoteką: zgrzewka 4 jogurtów jest w kartotece jedną sztuką.
        DeliveryEntryService.Pack multipack = DeliveryEntryService.knownPack(new BigDecimal("30.00"),
                new BigDecimal("5.00"), "JOGURT 4X125G");
        assertThat(multipack.size()).isEqualTo(6);
        assertThat(PackCount.cartonFromName("JOGURT 12X150G")).isNull();
        assertThat(DeliveryEntryService.knownPack(new BigDecimal("30.00"), null, "JOGURT 12X150G").size())
                .isEqualTo(12);
    }

    @Test
    void recentDeliveriesWinOverRetailPackContentInName() {
        // Faktura Czachorowskiego FS 1505/MAG/12/2026: „10 szt” to zawartość opakowania jaj, nie karton.
        DeliveryEntryService.Pack eggs = DeliveryEntryService.knownPack(new BigDecimal("8.50"), new BigDecimal("8.80"),
                new BigDecimal("8.99"), "Jaja z wolnego wybiegu z kurnika  L 10 szt");
        assertThat(eggs.size()).isEqualTo(1);
        assertThat(eggs.flag()).isNull();
        assertThat(DeliveryEntryService.knownPack(new BigDecimal("7.99"), new BigDecimal("6.99"),
                new BigDecimal("7.99"), "Jaja przepiórcze ZŁOTY PTAK, 18 szt. (PLASTIK)").size()).isEqualTo(1);
        assertThat(DeliveryEntryService.knownPack(new BigDecimal("9.75"), new BigDecimal("8.47"),
                new BigDecimal("9.75"), "Jaja ekologiczne PREMIUM 10 szt kl M").size()).isEqualTo(1);
        // Karton papierosów: przyjęcia po cenie paczki, więc dalej 10 (też przy cenie z kartoteki za karton).
        assertThat(DeliveryEntryService.knownPack(new BigDecimal("204.60"), new BigDecimal("204.60"),
                new BigDecimal("20.10"), "P.Ld Blue Super Line /10/ (26.50) TTT JTI B26").size()).isEqualTo(10);
        // Zestaw promocyjny 3 opakowań tych samych jaj (nowy EAN): 3 sztuki artykułu z kartoteki, cena za zestaw niższa.
        String set = "Zestaw promo (3 op.) Jaja przep. ZŁOTY PTAK";
        assertThat(PackCount.cartonFromName(set)).isEqualTo(3);
        assertThat(DeliveryEntryService.knownPack(new BigDecimal("21.99"), null, null, set).size()).isEqualTo(3);
        assertThat(DeliveryEntryService.knownPack(new BigDecimal("21.99"), new BigDecimal("6.99"),
                new BigDecimal("7.99"), set).size()).isEqualTo(3);
        assertThat(PackCount.fromName("WORKI NA SMIECI OPAK 60L")).isNull();
        assertThat(PackCount.fromName("Jaja przepiórcze ZŁOTY PTAK, 18 szt. (PLASTIK)")).isEqualTo(18);
        // Bez przyjęć jak dotąd: nazwa przed kartoteką, z uwagą.
        assertThat(DeliveryEntryService.knownPack(new BigDecimal("8.50"), new BigDecimal("8.80"), null,
                "Jaja L 10 szt").flag()).contains("podaje 10");
    }

    @Test
    void weighedArticleTakesKilogramsFromInvoiceName() {
        // Faktura Karbo FAS/0577/12/26: cena zakupu z kartoteki (7,90 i 11,70 zł) dawała 9 i 8 kg.
        assertThat(DeliveryEntryService.weightPack("Papryka czerwona kl.I -5kg (Hiszpania)",
                "PAPRYKA CZERWONA LUZ KL1", "kg", new BigDecimal("1.000")).size()).isEqualTo(5);
        DeliveryEntryService.Pack yellow = DeliveryEntryService.weightPack("Papryka żółta kl.I -5kg/op [Holandia]",
                "PAPRYKA ZOLTA LUZ KL1", "kg", new BigDecimal("1.000"));
        assertThat(yellow.size()).isEqualTo(5);
        assertThat(yellow.flag()).isNull();
        assertThat(DeliveryEntryService.weightPack("Pieczarka 2,5kg/op", "PIECZARKA LUZ", "kg", BigDecimal.ONE).flag())
                .contains("2,5KG");
        // Artykuł na sztuki, z własną wagą w nazwie, karton albo nazwa bez wagi: zasady jak dotąd.
        assertThat(DeliveryEntryService.weightPack("Ziemniaki 5kg", "ZIEMNIAKI WOREK", "szt.", BigDecimal.ONE)).isNull();
        assertThat(DeliveryEntryService.weightPack("Ser blok 2,3kg", "SER HAVARTI OK 2.3KG", "A.Wa", BigDecimal.ONE))
                .isNull();
        assertThat(DeliveryEntryService.weightPack("Kaszanka /10/ 2kg", "KASZANKA", "kg", BigDecimal.ONE)).isNull();
        assertThat(DeliveryEntryService.weightPack("Papryka czerwona", "PAPRYKA LUZ", "kg", BigDecimal.ONE)).isNull();
    }

    @Test
    void retailPackFromCartonIsSoldWhole() {
        // Faktury JORGE 69/03/2026/12 (10 opk) i 12/03/2026/12 (20 opk): przyjęte po cenie opakowania, bez dzielenia.
        assertThat(DeliveryEntryService.retailPack("M33 10/8 (CE)", "opk", new BigDecimal("10.00")).size()).isEqualTo(1);
        assertThat(DeliveryEntryService.retailPack("M33 10/8 (CE)", "opk", new BigDecimal("20.00")).size()).isEqualTo(1);
        assertThat(DeliveryEntryService.retailPack("JRC04 36/2 (CE)", "opk", new BigDecimal("36")).size()).isEqualTo(1);
        // Niepełny karton, inna jednostka, ułamek albo pojemność: nie ten zapis.
        assertThat(DeliveryEntryService.retailPack("M33 10/8 (CE)", "opk", new BigDecimal("5"))).isNull();
        assertThat(DeliveryEntryService.retailPack("M33 10/8 (CE)", "karton", new BigDecimal("10"))).isNull();
        assertThat(DeliveryEntryService.retailPack("WODA 6/1,5L", "op.", new BigDecimal("6"))).isNull();
        assertThat(DeliveryEntryService.retailPack("SOK 6/1L", "op.", new BigDecimal("6"))).isNull();
    }

    @Test
    void packFromPricesUsesNameOnlyToConfirm() {
        assertThat(pack("3.89", "3.89", "Baterie PHILIPS LR6/4/ BL Powerlife /48")).isEqualTo(1);
        assertThat(pack("17.00", "16.20", "Jaja w opak. zbiorcz. klasa L- 30 szt.")).isEqualTo(1);
        assertThat(pack("23.90", "23.90", "M33 10/8 (CE)")).isEqualTo(1);
        // Cena sztuki wzrosła: liczbę potwierdza nazwa. Bez niej iloraz musi być prawie całkowity.
        assertThat(pack("185.24", "14.81", "P.L&M First Cut Blue 100 /10/ (23.99)")).isEqualTo(10);
        assertThat(pack("72.62", "2.79", "GUSTO Chrupki kukurydziane")).isEqualTo(26);
        assertThat(pack("72.62", "2.60", "GUSTO Chrupki kukurydziane")).isEqualTo(28);
        assertThat(pack("10.00", "2.90", "CHRUPKI")).isNull();
        // Dwa razy wyższa cena bywa końcem promocji zakupu.
        assertThat(pack("10.00", "5.00", "CHRUPKI")).isNull();
        assertThat(pack("10.00", null, "CHRUPKI /24/")).isNull();
    }

    private static Integer pack(String unitNet, String pieceNet, String name) {
        return PackCount.fromPrices(new BigDecimal(unitNet), pieceNet == null ? null : new BigDecimal(pieceNet), name);
    }

    @Test
    void newArticleFarBelowSimilarPurchasePricesIsFlaggedAsClearance() {
        // Faktura FV/26/5416 (Centrala Piwna): nowe piwa Olbracht po 1,00 zł, asortyment dostawcy po 5-6 zł.
        List<CatalogListItem> similar = List.of(
                article("OLBRACHT KORONA OLBRACHTA BUT0", "690503", "4.99", "8.99"),
                article("OLBRACHT IMIETANKA BUT 0.5L BZ", "690503", "5.60", "8.99"),
                article("OLBRACHT PIERNIKFOCH 0.5L", "690503", "6.03", "10.99"),
                article("OLBRACHT POWRÓT KRÓLA BUT 0.5L", "690503", "6.07", "9.99"),
                article("TERMO KALESONY MESKIE", "560301", "0.50", "19.99"));
        DeliveryEntryService.Clearance clearance = DeliveryEntryService.clearance(new BigDecimal("1.00"), "690503",
                similar);
        assertThat(clearance.purchase()).isEqualByComparingTo("6.03");
        assertThat(clearance.sale()).isEqualByComparingTo("9.99");
        assertThat(clearance.flag()).startsWith("Cena zakupu 1,00 zł").contains("wyprzedaż").contains("mediana 6,03 zł")
                .contains("9,99 zł");
        // Bez podrodziny (pozycja bez EAN-u) też, a cena podobna do asortymentu przechodzi bez uwagi.
        assertThat(DeliveryEntryService.clearance(new BigDecimal("1.00"), null, similar)).isNotNull();
        assertThat(DeliveryEntryService.clearance(new BigDecimal("3.20"), "690503", similar)).isNull();
        // Za mało podobnych artykułów z ceną: brak odniesienia.
        assertThat(DeliveryEntryService.clearance(new BigDecimal("1.00"), "690503", similar.subList(0, 2))).isNull();
    }

    @Test
    void scaleCode24IsTheFirstSixDigitsOfAWeighedArticleCode() {
        assertThat(DeliveryEntryService.scaleCode24("2400010000000")).isEqualTo("240001");
        assertThat(DeliveryEntryService.scaleCode24("02421880012345")).isEqualTo("242188");
        assertThat(DeliveryEntryService.scaleCode24("2595230000000")).isNull();
        assertThat(DeliveryEntryService.scaleCode24("5902627013454")).isNull();
        assertThat(DeliveryEntryService.scaleCode24(null)).isNull();
    }

    @Test
    void weighedColdCutsAndCheeseAreRecognisedByFractionAndName() {
        assertThat(WeighedGoods.fractional(new BigDecimal("3.456"))).isTrue();
        assertThat(WeighedGoods.fractional(new BigDecimal("12.000"))).isFalse();
        assertThat(WeighedGoods.fractional(null)).isFalse();
        assertThat(WeighedGoods.region("SZYNKA WĘDZONA Z KOMINA ok. 2,5kg")).isEqualTo(WeighedGoods.COLD_CUTS);
        assertThat(WeighedGoods.region("Kiełbasa śląska")).isEqualTo(WeighedGoods.COLD_CUTS);
        assertThat(WeighedGoods.region("POLĘDWICA SOPOCKA")).isEqualTo(WeighedGoods.COLD_CUTS);
        assertThat(WeighedGoods.region("Szynka z serem")).isEqualTo(WeighedGoods.COLD_CUTS);
        assertThat(WeighedGoods.region("SER GOUDA blok")).isEqualTo(WeighedGoods.CHEESE);
        assertThat(WeighedGoods.region("Twaróg półtłusty")).isEqualTo(WeighedGoods.CHEESE);
        assertThat(WeighedGoods.region("Mozzarella")).isEqualTo(WeighedGoods.CHEESE);
        // Nie ser ani wędlina: warzywa, mięso surowe, deser, serwetki.
        assertThat(WeighedGoods.region("CEBULA ŻÓŁTA")).isNull();
        assertThat(WeighedGoods.region("Filet z kurczaka")).isNull();
        assertThat(WeighedGoods.region("DESER SEROWY")).isNull();
        assertThat(WeighedGoods.region("SERWETKI 33X33")).isNull();

        // Waga poniżej 1 kg w nazwie: może to kawałek na sztuki, uwaga do sprawdzenia.
        assertThat(WeighedGoods.pieceWarning("SZYNKA KONSERWOWA 150G", WeighedGoods.COLD_CUTS))
                .startsWith("Nazwa podaje wagę 150 g: może to wędlina w kawałku");
        assertThat(WeighedGoods.pieceWarning("SER GOUDA 0,5KG", WeighedGoods.CHEESE)).contains("500 g")
                .contains("ser w kawałku");
        assertThat(WeighedGoods.pieceWarning("SZYNKA WEDZONA OK. 2,5KG", WeighedGoods.COLD_CUTS)).isNull();
        assertThat(WeighedGoods.pieceWarning("POLEDWICA SOPOCKA", WeighedGoods.COLD_CUTS)).isNull();

        // Nazwa z kartoteki w całości w nazwie z faktury (Bruno Tassi, 2026-12-14).
        assertThat(WeighedGoods.nameContains("PP.KS.SALCESON WŁOSKI POLSKIE PRZYSMAKI STANDARD", "SALCESON WLOSKI"))
                .isTrue();
        assertThat(WeighedGoods.nameContains("KS.SALCESON Z ZIELONYM PIEPRZEM KRZYŚ", "SALCESON Z ZIELONYM PIEPRZEM"))
                .isTrue();
        assertThat(WeighedGoods.nameContains("KS.SALCESON BRUNSZWICKI KRZYŚ", "SALCESON WLOSKI")).isFalse();
        assertThat(WeighedGoods.nameContains("KS.SALCESON WŁOSKI KRZYŚ", "SALCESON")).isFalse();
        assertThat(WeighedGoods.nameContains("SZYNKA SZYNKA KONSERWOWA", "SZYNKA KONSERWOWA")).isTrue();

        // Podrodzina: od modelu w rejonie, potem jego propozycja w rejonie, potem podobny artykuł z kartoteki.
        List<CatalogListItem> similar = List.of(article("KIELBASA ZWYCZAJNA", "240101", "10", "15"),
                article("SZYNKA KRUCHA", "337502", "20", "30"));
        assertThat(DeliveryEntryService.weighedSubfamily("33", "337501", List.of(), similar)).isEqualTo("337501");
        assertThat(DeliveryEntryService.weighedSubfamily("33", "240101", List.of("240101", "337601"), similar))
                .isEqualTo("337601");
        assertThat(DeliveryEntryService.weighedSubfamily("33", "240101", List.of("240101"), similar))
                .isEqualTo("337502");
        assertThat(DeliveryEntryService.weighedSubfamily("32", null, List.of(), similar)).isNull();
    }

    private static CatalogListItem article(String name, String subfamily, String purchase, String sale) {
        return new CatalogListItem(name, null, name, "OLBRACHT", null, subfamily, null, new BigDecimal(purchase),
                new BigDecimal(sale), null, null, null, false);
    }

    @Test
    void cigarettePriceComesFromTheBanderoleInInvoiceName() {
        BigDecimal vat = new BigDecimal("23");
        String name = "P.L&M Blue Loft Ks Slim /10/ (23.50) TTT PM B26";
        assertThat(DeliveryEntryService.banderolePrice(name, new BigDecimal("18.097"), vat))
                .isEqualByComparingTo("23.50");
        // Karton liczony jako jedna sztuka: cena zakupu wyższa niż z banderoli, więc to nie cena tej sztuki.
        assertThat(DeliveryEntryService.banderolePrice(name, new BigDecimal("180.97"), vat)).isNull();
        assertThat(DeliveryEntryService.banderolePrice("MLEKO 3,2% /12/", new BigDecimal("2.50"), vat)).isNull();
        assertThat(DeliveryEntryService.banderolePrice("SER (1.99) (2.99)", new BigDecimal("1.00"), vat)).isNull();
    }

    @Test
    void longNameIsShortenedKeepingTheMeasure() {
        Measure measure = Measure.parse("400G");
        String fitted = ArticleName.fit("JOGURT NATURALNY GESTY KREMOWY WIEJSKI 400G", measure, 30);
        assertThat(fitted).hasSizeLessThanOrEqualTo(30).endsWith(" 400G").startsWith("JOGU").contains("NATU ")
                .doesNotContain(".");
        // Kropki z faktury też znikają, ułamek w mierze dostaje przecinek.
        assertThat(ArticleName.fit("SALATA KR. POCH. LODOWA ZIELONA SWIEZA 1.5KG", Measure.parse("1.5KG"), 30))
                .hasSizeLessThanOrEqualTo(30).doesNotContain(".").endsWith(" 1,5KG");
        assertThat(ArticleName.withoutDots("KR. POCH. 0.5L")).isEqualTo("KR POCH 0,5L");
        assertThat(ArticleName.fit("CHLEB 350G", Measure.parse("350G"), 30)).isEqualTo("CHLEB 350G");
        assertThat(ArticleName.fit("ABCDEFGHIJKLMNOPQRSTUVWXYZABCDEFGHIJ", null, 30)).hasSize(30);
    }

    @Test
    void depositMatchesInvoiceWithNewCanAndCatalogBottle() {
        List<DepositCheck.Item> items = List.of(
                new DepositCheck.Item(1, true, (short) 80, new BigDecimal("6"), "WODA 1,5L", false),
                new DepositCheck.Item(2, false, null, new BigDecimal("24"), "PIWO PUSZKA 0,5L", true),
                new DepositCheck.Item(3, true, null, new BigDecimal("10"), "CHLEB 350G", false));
        DepositCheck.Result result = DepositCheck.check(items, KINDS, new BigDecimal("15.00"));
        assertThat(result.problem()).isNull();
        assertThat(result.toSet()).isEqualTo(Map.of(2, (short) 70));
        assertThat(result.expected()).isEqualByComparingTo("15.00");
    }

    @Test
    void depositMismatchGoesToVerification() {
        List<DepositCheck.Item> items = List.of(
                new DepositCheck.Item(1, true, (short) 80, new BigDecimal("6"), "WODA 1,5L", false));
        DepositCheck.Result result = DepositCheck.check(items, KINDS, new BigDecimal("1.00"));
        assertThat(result.problem()).contains("1,00").contains("3,00");
        assertThat(DepositCheck.check(List.of(), KINDS, BigDecimal.ZERO).problem()).isNull();
    }

    @Test
    void catalogArticleWithoutDepositCodeIsFixedWhenSumNeedsIt() {
        List<DepositCheck.Item> items = List.of(
                new DepositCheck.Item(1, true, null, new BigDecimal("12"), "NAPOJ COLA PUSZ 330ML", false));
        DepositCheck.Result result = DepositCheck.check(items, KINDS, new BigDecimal("6.00"));
        assertThat(result.problem()).isNull();
        assertThat(result.toSet()).isEqualTo(Map.of(1, (short) 70));
    }

    @Test
    void newArticleWithoutPackageWordGetsKindFromAmountOnlyWhenOneFits() {
        List<DepositCheck.Item> glass = List.of(
                new DepositCheck.Item(1, false, null, new BigDecimal("20"), "PIWO JASNE 0,5L", true));
        assertThat(DepositCheck.check(glass, KINDS, new BigDecimal("20.00")).toSet()).isEqualTo(Map.of(1, (short) 92));
        // 0,50 zł mają i puszka, i PET: rodzaju nie da się ustalić z kwoty.
        DepositCheck.Result ambiguous = DepositCheck.check(glass, KINDS, new BigDecimal("10.00"));
        assertThat(ambiguous.problem()).contains("wybierz kod kaucji");
    }

    @Test
    void slicedMeatAndCannedFoodHaveNoDeposit() {
        // „PLASTRY” to nie plastikowa butelka, a puszka z jedzeniem nie ma kaucji.
        for (String name : List.of("420 GSI MORTADELA PISTACJE PLASTRY 250G MORTADELA PISTACJE PLAST 250G",
                "SZYNKA PLASTRY", "GROSZEK KONSERWOWY PUSZKA 400 G")) {
            DepositCheck.Result result = DepositCheck.check(List.of(
                    new DepositCheck.Item(1, false, null, BigDecimal.TEN, name, false)), KINDS, BigDecimal.ZERO);
            assertThat(result.toSet()).as(name).isEmpty();
            assertThat(result.problem()).as(name).isNull();
        }
        assertThat(DepositCheck.guess("WODA BUTELKA PLASTIKOWA 1,5L", KINDS)).isEqualTo((short) 80);
        assertThat(DepositCheck.guess("NAPÓJ BUT. PLAST 1L", KINDS)).isEqualTo((short) 80);
    }

    @Test
    void packagedGoodsInvoicedByWeightBecomePieces() {
        // OSM Śrem FV-T/H/26/12/879: waga i cena za kg, a w sklepie paczki.
        assertPieces("2.400", "28.35", "68.04", "0.200", "5.67", "12", "5.67");
        assertPieces("3.000", "17.65", "52.95", "0.250", "4.69", "12", "4.4125");
        assertPieces("1.000", "13.00", "13.00", "0.250", "3.25", "4", "3.25");
        assertPieces("2.000", "15.50", "31.00", "0.250", "4.10", "8", "3.875");
        // Cena z faktury jest już ceną paczki (jednostka „kg” przez pomyłkę).
        assertThat(WeightInvoiced.pieces(new BigDecimal("12"), new BigDecimal("5.67"), new BigDecimal("68.04"),
                new BigDecimal("0.200"), new BigDecimal("5.67"))).isNull();
        // Waga nie dzieli się na całe paczki: towar na wagę.
        assertThat(WeightInvoiced.pieces(new BigDecimal("1.859"), new BigDecimal("15.30"), new BigDecimal("28.44"),
                new BigDecimal("0.250"), null)).isNull();
        // Bez ceny odniesienia przeliczenie jest do sprawdzenia.
        assertThat(WeightInvoiced.pieces(new BigDecimal("2.4"), new BigDecimal("28.35"), null,
                new BigDecimal("0.2"), null).confirmed()).isFalse();
    }

    private static void assertPieces(String kilograms, String price, String net, String content, String reference,
            String quantity, String unitNet) {
        WeightInvoiced.Pieces pieces = WeightInvoiced.pieces(new BigDecimal(kilograms), new BigDecimal(price),
                new BigDecimal(net), new BigDecimal(content), new BigDecimal(reference));
        assertThat(pieces.quantity()).isEqualByComparingTo(quantity);
        assertThat(pieces.unitNet()).isEqualByComparingTo(unitNet);
        assertThat(pieces.confirmed()).isTrue();
    }

    @Test
    void depositMacroSetsCodeOnArticleCard() {
        String macro = DepositMacro.build(List.of(new DepositMacro.Item("5900000000017", (short) 70)));
        assertThat(macro).contains("WEBKEY|Mercalys|txtZ4_CodeEAN_TxtBox|^a5900000000017{Enter}")
                .contains("WEBKEY|Mercalys|lstZ45_Consigne_TxtBox|^a70{Tab}")
                .contains("WEBCLICK|Mercalys|btnB6_Valider_LnkBouton")
                .endsWith("WINMIN|Mercalys ahk_exe Mercalys.exe\r\n");
    }
}
