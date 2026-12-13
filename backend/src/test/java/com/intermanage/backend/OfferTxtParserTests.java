package com.intermanage.backend;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.intermanage.backend.offer.component.OfferTxtParser;
import com.intermanage.backend.offer.component.OfferTxtParser.Line;

/** Oferta hurtowni z pliku .txt: wiersze z prawdziwego maila (12.12.2026) zapisane w kodowaniu DOS (CP852). */
class OfferTxtParserTests {

    static final String SAMPLE = String.join("\r\n",
            "Linia:Nazwa{ BIS BB Wódka Ogiński Vodka 0.5L 40% - Stock /52716/}Kod{5900398023634}Vat{23}Jm{szt}"
                    + "Asortyment{}Sww{}PKWiU{}Ilosc{0}Cena{n26.99}Wartosc{n0.00}IleWOpak{12.00}CenaSp{b0.00}",
            "Linia:Nazwa{ BIS Stock 90Ml Mix A24 Żołądkowa Gorzka 25%-32%: Trad. 8szt + Mięta 12szt + Rzeka "
                    + "Limonka/Mięta 4s}Kod{5902573905919}Vat{23}Jm{zest}Asortyment{}Sww{}PKWiU{}Ilosc{0}"
                    + "Cena{n138.96}Wartosc{n0.00}IleWOpak{1.00}CenaSp{b0.00}",
            "Linia:Nazwa{ BIS Stock Wódka 200Ml Czysta De Luxe 40% /219-5/}Kod{5902573004254}Vat{23}Jm{szt}"
                    + "Asortyment{}Sww{}PKWiU{}Ilosc{0}Cena{n11.99}Wartosc{n0.00}IleWOpak{20.00}CenaSp{b0.00}",
            "Linia:Nazwa{ BISP Black 250ML Energy Drink Classic Puszka - FoodCare  <PCM> KAUCJA /61025}"
                    + "Kod{5901861002453}Vat{23}Jm{szt}Asortyment{}Sww{}PKWiU{}Ilosc{0}Cena{n1.59}Wartosc{n0.00}"
                    + "IleWOpak{24.00}CenaSp{b0.00}",
            "Linia:Nazwa{ BISP Amino Nudle Zupa Inst.Rosół Z Kury Z Mak.59G - Unilever TOP.}Kod{8711200336173}"
                    + "Vat{5}Jm{szt}Asortyment{}Sww{}PKWiU{}Ilosc{0}Cena{b1.69}Wartosc{n0.00}IleWOpak{22.00}"
                    + "CenaSp{b2.49}",
            "");

    @Test
    void readsDosEncodedOfferWithPolishLetters() {
        List<Line> lines = OfferTxtParser.parse(SAMPLE.getBytes(Charset.forName("IBM852")));

        assertThat(lines).hasSize(5);
        Line vodka = lines.getFirst();
        assertThat(vodka.position()).isEqualTo(1);
        assertThat(vodka.name()).isEqualTo("BIS BB Wódka Ogiński Vodka 0.5L 40% - Stock");
        assertThat(vodka.supplierCode()).isEqualTo("52716");
        assertThat(vodka.ean()).isEqualTo("5900398023634");
        assertThat(vodka.vatRate()).isEqualByComparingTo("23");
        assertThat(vodka.unit()).isEqualTo("szt");
        assertThat(vodka.netPrice()).isEqualByComparingTo("26.99");
        assertThat(vodka.packSize()).isEqualByComparingTo("12");
        assertThat(vodka.salePriceGross()).isNull();
        assertThat(vodka.deposit()).isFalse();

        // Ukośnik w środku nazwy to nie numer towaru hurtowni.
        assertThat(lines.get(1).name()).startsWith("BIS Stock 90Ml Mix A24 Żołądkowa Gorzka").endsWith("Mięta 4s");
        assertThat(lines.get(1).supplierCode()).isNull();
        assertThat(lines.get(1).unit()).isEqualTo("zest");
        assertThat(lines.get(2).supplierCode()).isEqualTo("219-5");

        // Numer bez zamykającego ukośnika i kaucja.
        Line black = lines.get(3);
        assertThat(black.supplierCode()).isEqualTo("61025");
        assertThat(black.name()).isEqualTo("BISP Black 250ML Energy Drink Classic Puszka - FoodCare <PCM> KAUCJA");
        assertThat(black.deposit()).isTrue();

        // Cena brutto przeliczona na netto ze stawki, sugerowana cena sprzedaży.
        Line soup = lines.get(4);
        assertThat(soup.name()).contains("Rosół");
        assertThat(soup.netPrice()).isEqualByComparingTo(new BigDecimal("1.6095"));
        assertThat(soup.salePriceGross()).isEqualByComparingTo("2.49");
    }

    @Test
    void readsUtf8AndWindows1250Too() {
        assertThat(OfferTxtParser.parse(SAMPLE.getBytes(StandardCharsets.UTF_8)).getFirst().name())
                .contains("Wódka Ogiński");
        assertThat(OfferTxtParser.parse(SAMPLE.getBytes(Charset.forName("windows-1250"))).get(1).name())
                .contains("Żołądkowa");
    }

    @Test
    void otherFilesAreNotOffers() {
        assertThat(OfferTxtParser.isOffer("Dzień dobry,\r\nw załączniku oferta.".getBytes(StandardCharsets.UTF_8)))
                .isFalse();
        assertThat(OfferTxtParser.isOffer(SAMPLE.getBytes(StandardCharsets.UTF_8))).isTrue();
    }
}
