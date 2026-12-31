package com.intermanage.backend.stocktake.dto;

import java.util.Arrays;

/**
 * Co stało się z marką albo artykułem. {@code code} to nazwa w poleceniu dla modelu, {@code check} zastępuje poradę
 * modelu, gdy jej nie ma albo nie da się jej wykonać przy zatrzymanych stanach. Kolejność = kolejność na raporcie.
 */
public enum AnomalyType {
    SENT_WITHOUT_RECEIPT("WYDANIE_BEZ_PRZYJECIA", "Wydane do sklepów bez przyjęcia",
            "Nie licz ponownie, różnica jest z dokumentu. Zapytaj osobę, która wystawiała MM."),
    SET_SOLD_AS_PIECES("ZESTAW_NA_SZTUKI", "Zestaw sprzedawany na sztuki",
            "Nie licz ponownie. Ustal, jak skanować zestaw przy sprzedaży i liczeniu."),
    CODE_SWAP("ZAMIANA_KODU", "Ten sam towar, dwa kody", "Sprawdź, czy przy liczeniu skanowano właściwy kod."),
    DELIVERY_TWICE("DOSTAWA_WPISANA_DWA_RAZY", "Dostawa wpisana dwa razy",
            "Porównaj oba przyjęcia z fakturami dostawcy."),
    DELIVERY_MISSING("DOSTAWA_NIEPOLICZONA_LUB_NIEDOWIEZIONA", "Dostawa niepoliczona lub niedowieziona",
            "Poszukaj towaru na zapleczu i porównaj fakturę z potwierdzeniem odbioru."),
    NOT_COUNTED("POMINIETY_PRZY_LICZENIU", "Pominięte przy liczeniu", "Policz ponownie na półce, zapleczu i standach."),
    WRONG_CODE_IN_PROTOCOL("ZLY_KOD_W_PROTOKOLE", "Zły kod w protokole przeniesienia",
            "Nie licz ponownie, różnica jest z dokumentu."),
    GRATIS_WITHOUT_GOODS("GRATISY_BEZ_TOWARU", "Gratisy dopisane, towaru nie policzono",
            "Poszukaj gratisów na zapleczu i standach."),
    NO_RECEIPT("PRZYJECIE_BEZ_DOKUMENTU", "Towar bez przyjęcia",
            "Poproś dostawcę o listę faktur i porównaj ją z przyjęciami."),
    LOSS("UBYTEK_DO_OBSERWACJI", "Ubytek do obserwacji", "Policz ponownie i sprawdź stałe miejsca ekspozycji."),
    UNEXPLAINED("NIEWYJASNIONE", "Bez wyjaśnienia", "Policz ponownie i sprawdź, czy skanowano właściwy kod.");

    private final String code;
    private final String label;
    private final String check;

    AnomalyType(String code, String label, String check) {
        this.code = code;
        this.label = label;
        this.check = check;
    }

    public String code() {
        return code;
    }

    public String label() {
        return label;
    }

    public String check() {
        return check;
    }

    public static AnomalyType of(String code) {
        return Arrays.stream(values()).filter(type -> type.code.equals(code)).findFirst().orElse(UNEXPLAINED);
    }
}
