package com.intermanage.backend.plucard.component;

import java.math.BigDecimal;
import java.util.List;

import com.intermanage.backend.plucard.entity.PluProductType;

/** Odczyt zdjęcia etykiety produktu (w testach podmieniany). */
public interface PluLabelReader {

    /**
     * {@code articles}: artykuły wagowe sklepu („nazwa | marka | nomenklatura”), numerowane od 1 w tej kolejności.
     */
    Reading read(byte[] content, String contentType, List<String> articles);

    /**
     * Odczyt: nazwa z etykiety, teksty jak na etykiecie (czyści je dopiero serwis; wartości odżywcze idą do Zestawu
     * za składem), rodzaj towaru, numer artykułu z listy (0 = żaden) z pewnością 0..1, do 3 kolejnych podobnych
     * i cyfry kodów kreskowych z etykiety (serwis szuka najpierw po nich, propozycje AI są dopiero wtedy, gdy kod
     * nic nie znajdzie).
     */
    record Reading(String labelName, String composition, String nutrition, String producer, String storage,
            PluProductType productType, int articleNo, BigDecimal confidence, List<Integer> alternatives,
            List<String> barcodes) {
    }
}
